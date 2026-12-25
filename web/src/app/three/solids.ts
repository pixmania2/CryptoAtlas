import {
  BufferAttribute, BufferGeometry, ConeGeometry, DirectionalLight, HemisphereLight, MeshPhysicalMaterial, NeutralToneMapping, PCFShadowMap, PMREMGenerator, Scene,
  SphereGeometry, TorusGeometry, WebGLRenderer,
} from 'three';
import { RoomEnvironment } from 'three/addons/environments/RoomEnvironment.js';
import { RoundedBoxGeometry } from 'three/addons/geometries/RoundedBoxGeometry.js';
import { mergeGeometries } from 'three/addons/utils/BufferGeometryUtils.js';
import { Verdict } from '../model';

/*
 * The solids and the light that every 3D picture in the app shares. Import this file only from code that is itself
 * loaded with import(), so that three.js stays out of the first download.
 */

/** The solid of a verdict, about one unit wide around its middle: the flat mark from verdict.ts with a third side. */
export function solidGeometry(verdict: Verdict, many = 1): BufferGeometry {
  switch (verdict) {
    case 'WEAK':
      return new ConeGeometry(0.6, 0.98, 3).rotateY(Math.PI + 0.25);
    case 'QUANTUM':
      return mergeGeometries([halfCrystal(false), halfCrystal(true)]);
    case 'WITHDRAWN':
      return new RoundedBoxGeometry(0.78, 0.78, 0.78, 3, 0.09);
    case 'UNKNOWN':
      return new TorusGeometry(0.33, 0.13, 14, 36);
    case 'OK':
      return many > 500 ? new SphereGeometry(0.42, 16, 11) : new SphereGeometry(0.42, 28, 18);
  }
}

/** One half of a crystal, for pictures in which it breaks open. */
export function halfCrystal(lower: boolean): BufferGeometry {
  const g = facets(new ConeGeometry(0.56, 0.58, 4)).translate(0, 0.29, 0).rotateY(0.3);
  return lower ? g.rotateX(Math.PI).rotateY(0.6) : g; // turned back, so that the two halves meet
}

/** Without a colour yet. Take it from the page: the variable of the verdict that ends in "-pop". */
export function solidMaterial(verdict: Verdict): MeshPhysicalMaterial {
  if (verdict === 'QUANTUM') {
    return cut(new MeshPhysicalMaterial({ roughness: 0.16, metalness: 0.2, flatShading: true, clearcoat: 1, clearcoatRoughness: 0.05, iridescence: 0.8, iridescenceIOR: 1.5, envMapIntensity: 1.7 }));
  }
  return new MeshPhysicalMaterial({ roughness: { WEAK: 0.55, WITHDRAWN: 0.4, UNKNOWN: 0.3, OK: 0.22 }[verdict], flatShading: verdict === 'WEAK', clearcoat: verdict === 'WEAK' ? 0.2 : 0.8, clearcoatRoughness: 0.15 });
}

/** Sets up tone, shadows and the light from all around. Add a sun of your own. Returns what undoes it. */
export function studio(renderer: WebGLRenderer, scene: Scene): () => void {
  renderer.toneMapping = NeutralToneMapping;
  renderer.shadowMap.enabled = true;
  renderer.shadowMap.type = PCFShadowMap;
  const light = new PMREMGenerator(renderer);
  const room = new RoomEnvironment();
  const environment = light.fromScene(room, 0.03).texture;
  scene.environmentIntensity = 0.48;
  scene.environment = environment;
  room.dispose();
  light.dispose();
  scene.add(new HemisphereLight(0xffffff, 0x9088a8, 0.35));
  return () => environment.dispose();
}

/** The one light that casts shadows. Fit its shadow camera to the picture. */
export function sunlight(): DirectionalLight {
  const sun = new DirectionalLight(0xffffff, 2.1);
  sun.castShadow = true;
  sun.shadow.mapSize.set(2048, 2048);
  sun.shadow.radius = 5;
  sun.shadow.normalBias = 0.05;
  return sun;
}

/** Reads the page's colours as they are now, in its light or dark scheme. */
export function pageColors(host: HTMLElement): (name: string) => string {
  return (name) => {
    const probe = host.appendChild(document.createElement('i'));
    probe.style.color = `var(--${name})`;
    const color = getComputedStyle(probe).color;
    probe.remove();
    return color;
  };
}

/** From 0 to 1, slow at both ends. */
export function ease(t: number): number {
  const x = Math.max(0, Math.min(1, t));
  return x < 0.5 ? 4 * x * x * x : 1 - Math.pow(-2 * x + 2, 3) / 2;
}

/** One step towards a value, and the value itself once it is close. */
export function near(now: number, wanted: number, speed: number): number {
  return Math.abs(wanted - now) < 0.004 ? wanted : now + (wanted - now) * speed;
}

/** Gives every corner of a facet its own number, from which the edges can be found when it is drawn. */
function facets(g: BufferGeometry): BufferGeometry {
  const flat = g.toNonIndexed();
  const normal = flat.getAttribute('normal');
  const corner = new Float32Array(normal.count * 3).fill(1);
  for (let i = 0; i < normal.count; i++) {
    if (Math.abs(normal.getY(i)) < 0.95) {
      corner.set([0, 1, 2].map((k) => (i % 3 === k ? 1 : 0)), i * 3);
    }
  }
  flat.setAttribute('corner', new BufferAttribute(corner, 3));
  g.dispose();
  return flat;
}

/** Bright edges and a deeper colour towards the points, as in a cut stone. */
function cut(material: MeshPhysicalMaterial): MeshPhysicalMaterial {
  material.onBeforeCompile = (shader) => {
    shader.vertexShader = shader.vertexShader
      .replace('#include <common>', '#include <common>\nattribute vec3 corner;\nvarying vec3 vCorner;\nvarying float vDepth;')
      .replace('#include <begin_vertex>', '#include <begin_vertex>\nvCorner = corner;\nvDepth = abs(position.y) / 0.58;');
    shader.fragmentShader = shader.fragmentShader
      .replace('#include <common>', '#include <common>\nvarying vec3 vCorner;\nvarying float vDepth;')
      .replace('#include <color_fragment>', '#include <color_fragment>\ndiffuseColor.rgb *= mix(1.2, 0.62, vDepth);')
      .replace(
        '#include <emissivemap_fragment>',
        `#include <emissivemap_fragment>
        vec3 near = vCorner / max(fwidth(vCorner), vec3(1e-4));
        float edge = 1.0 - smoothstep(0.4, 1.8, min(near.x, min(near.y, near.z)));
        totalEmissiveRadiance += (diffuse * 0.5 + 0.35) * edge;`,
      );
  };
  return material;
}
