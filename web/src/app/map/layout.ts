import { CryptoMap, MapEdge, MapNode, NodeKind, Verdict } from '../model';
import { VERDICTS } from '../words';

/**
 * Where everything on the map stands. Nothing here draws. A solid is about one unit wide, and a floor carries what the
 * floors above it lean on: servers at the top, algorithms at the bottom.
 */

export type Vec = [number, number, number];

export interface Placed {
  node: MapNode;
  /** The middle of its foot. */
  at: Vec;
  /** Grows with the number of findings. */
  size: number;
}

/** A piece of ground. Algorithms have one for each verdict, every other floor has one. */
export interface Plate {
  floor: string;
  /** Set on the ground of algorithms. */
  verdict: Verdict | null;
  count: number;
  /** The middle of its upper side. */
  at: Vec;
  width: number;
  depth: number;
}

export interface Layout {
  placed: Placed[];
  plates: Plate[];
  edges: MapEdge[];
}

const FLOORS: { title: string; kinds: NodeKind[] }[] = [
  { title: 'Servers', kinds: ['ENDPOINT'] },
  { title: 'Services', kinds: ['PROJECT', 'SERVICE'] },
  { title: 'Modules', kinds: ['MODULE'] },
  { title: 'Keys and libraries', kinds: ['KEY', 'LIBRARY'] },
  { title: 'Algorithms', kinds: ['ALGORITHM'] },
];
const FLOOR_HEIGHT = 4.2;
/** Room for one solid with its name, to the side and to the back. */
const WIDE = 2.6;
const DEEP = 2.2;
const BETWEEN = 0.7;
/** How much of a floor's height and of its depth is seen from the usual place of the camera. */
const SEEN_HEIGHT = 0.88;
const SEEN_DEPTH = 0.48;

/** What the map can leave out: algorithms by their verdict, and modules in which no cryptography was found. */
export type Group = Verdict | 'EMPTY';

/** Null for what is always drawn. Hiding a part with cryptography would also hide what it is connected to. */
export function groupOf(n: MapNode): Group | null {
  return n.kind === 'ALGORITHM' ? n.verdict : n.kind === 'MODULE' && !n.verdict ? 'EMPTY' : null;
}

export function visible(map: CryptoMap, hidden: ReadonlySet<Group>): MapNode[] {
  return map.nodes.filter((n) => !hidden.has(groupOf(n)!)).sort(byConcern);
}

/**
 * Stands every visible node on the floor for its kind, the worst ones to the left. The floors are as deep as makes the
 * whole map largest in a space of the given shape.
 *
 * @param aspect the space's width divided by its height
 */
export function arrange(map: CryptoMap, hidden: ReadonlySet<Group>, aspect: number): Layout {
  const nodes = visible(map, hidden);
  const floors = FLOORS.map((f) => {
    const own = nodes.filter((n) => f.kinds.includes(n.kind));
    const groups = f.title === 'Algorithms' ? VERDICTS.map((v) => ({ verdict: v as Verdict | null, nodes: own.filter((n) => n.verdict === v) })) : [{ verdict: null, nodes: own }];
    return { title: f.title, groups: groups.filter((g) => g.nodes.length) };
  }).filter((f) => f.groups.length);
  const { depths, heights } = bestFit(floors.map((f) => f.groups.map((g) => g.nodes.length)), aspect);

  const placed: Placed[] = [];
  const plates: Plate[] = [];
  floors.forEach((floor, i) => {
    const [deep, y] = [depths[i], heights[i]];
    let x = -widthOf(floor.groups.map((g) => g.nodes.length), deep) / 2;
    for (const g of floor.groups) {
      const columns = Math.ceil(g.nodes.length / deep);
      const depth = Math.min(deep, g.nodes.length);
      const width = columns * WIDE;
      g.nodes.forEach((node, k) => {
        placed.push({ node, at: [x + (Math.floor(k / deep) + 0.5) * WIDE, y, ((k % deep) - (deep - 1) / 2) * DEEP], size: sizeOf(node) });
      });
      plates.push({ floor: floor.title, verdict: g.verdict, count: g.nodes.length, at: [x + width / 2, y, ((depth - deep) / 2) * DEEP], width, depth: depth * DEEP });
      x += width + BETWEEN;
    }
  });
  const shown = new Set(placed.map((p) => p.node.key));
  return { placed, plates, edges: map.edges.filter((e) => shown.has(e.from) && shown.has(e.to)) };
}

function widthOf(groups: number[], rows: number): number {
  return groups.reduce((sum, n) => sum + Math.ceil(n / rows) * WIDE + BETWEEN, -BETWEEN);
}

interface Fit {
  /** Rows on each floor. */
  depths: number[];
  heights: number[];
}

/** Tries every number of rows, and keeps the one that makes the picture largest. */
function bestFit(floors: number[][], aspect: number): Fit {
  let best: Fit & { scale: number } = { depths: [], heights: [], scale: 0 };
  for (let rows = 1; rows <= Math.max(1, ...floors.flat()); rows++) {
    const widest = Math.max(0, ...floors.map((f) => widthOf(f, rows)));
    // A floor with one ground needs no more rows than its nodes fill when it is as wide as the widest.
    const depths = floors.map((f) => (f.length > 1 ? rows : Math.min(rows, Math.ceil(f[0] / Math.max(1, Math.floor((widest + 0.001) / WIDE))))));
    const heights = floors.map(() => 0);
    for (let i = floors.length - 2; i >= 0; i--) {
      // Deep floors need more air between them, or the upper one hides the lower.
      const between = ((depths[i] + depths[i + 1]) / 2) * DEEP * (SEEN_DEPTH / SEEN_HEIGHT);
      heights[i] = heights[i + 1] + Math.max(FLOOR_HEIGHT, 2 + between);
    }
    const height = (heights[0] + 1.5) * SEEN_HEIGHT + ((depths[0] + depths.at(-1)!) / 2) * DEEP * SEEN_DEPTH;
    const scale = Math.min(aspect / widest, 1 / height);
    if (scale > best.scale) {
      best = { depths, heights, scale };
    }
  }
  return best;
}

/** From 1 for a single finding to 1.6 for 32 and more. */
function sizeOf(n: MapNode): number {
  return 1 + 0.12 * Math.min(5, Math.log2(Math.max(1, n.findings.length)));
}

function byConcern(a: MapNode, b: MapNode): number {
  return rank(a) - rank(b) || a.label.localeCompare(b.label);
}

function rank(n: MapNode): number {
  return n.verdict ? VERDICTS.indexOf(n.verdict) : VERDICTS.length;
}

/** Which end of a link leans on the other. A server does not lean on the services behind it for its algorithms, but it does stop with them. */
export function ends(e: MapEdge): { upper: string; lower: string } {
  return e.link === 'SERVES' ? { upper: e.to, lower: e.from } : { upper: e.from, lower: e.to };
}

export interface Reach {
  /** Everything that leans on the node, however indirectly, with the number of links between: what a change can affect. */
  above: Map<string, number>;
  /** What the node itself leans on. */
  below: Set<string>;
}

export function reach(edges: MapEdge[], key: string): Reach {
  const leaning = new Map<string, string[]>();
  const below = new Set<string>();
  for (const e of edges) {
    const { upper, lower } = ends(e);
    leaning.set(lower, [...(leaning.get(lower) ?? []), upper]);
    if (upper === key) {
      below.add(lower);
    }
  }
  const above = new Map<string, number>();
  const queue = [key];
  for (const at of queue) {
    for (const upper of leaning.get(at) ?? []) {
      if (upper !== key && !above.has(upper)) {
        above.set(upper, (above.get(at) ?? 0) + 1);
        queue.push(upper);
      }
    }
  }
  return { above, below };
}
