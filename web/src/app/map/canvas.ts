import { Component, DestroyRef, ElementRef, afterNextRender, computed, effect, inject, input, output, signal, viewChild } from '@angular/core';
import cytoscape, { Core, ElementDefinition, StylesheetJson } from 'cytoscape';
import { CryptoMap, Verdict } from '../model';
import { SHAPES } from '../verdict';
import { VERDICTS } from '../words';
import { Group, Layout, NODE_HEIGHT, arrange, reach } from './layout';

/** Draws a layout. The page around it offers the same nodes as a list, for keyboards and screen readers. */
@Component({
  selector: 'atlas-map-canvas',
  template: `
    <div #box class="box" aria-hidden="true"></div>
    <div class="zoom">
      <button class="button" type="button" (click)="zoom(1.3)" aria-label="Zoom in">+</button>
      <button class="button" type="button" (click)="zoom(1 / 1.3)" aria-label="Zoom out">−</button>
      <button class="button" type="button" (click)="fit()">Fit</button>
    </div>
  `,
  styles: `
    :host {
      position: relative;
      display: block;
      min-height: 0;
    }
    .box {
      position: absolute;
      inset: 0;
    }
    .zoom {
      position: absolute;
      right: 16px;
      bottom: 16px;
      display: flex;
      gap: 4px;
    }
  `,
})
export class MapCanvas {
  readonly map = input.required<CryptoMap>();
  readonly hidden = input.required<ReadonlySet<Group>>();
  readonly selected = input<string | null>(null);
  readonly pick = output<string | null>();

  private readonly box = viewChild.required<ElementRef<HTMLElement>>('box');
  private readonly aspect = signal(1.4);
  private readonly layout = computed(() => arrange(this.map(), this.hidden(), this.aspect()));
  private graph?: Core;
  /** What was drawn where, so that the view is only reset when that changes. */
  private drawn = '';

  constructor() {
    const dark = matchMedia('(prefers-color-scheme: dark)');
    const restyle = () => this.graph?.style(this.style());
    dark.addEventListener('change', restyle);
    const resized = new ResizeObserver(([e]) => {
      if (e.contentRect.height) {
        this.aspect.set(Math.round((e.contentRect.width / e.contentRect.height) * 10) / 10);
      }
    });
    inject(DestroyRef).onDestroy(() => {
      resized.disconnect();
      dark.removeEventListener('change', restyle);
      this.graph?.destroy();
    });
    afterNextRender(() => {
      this.start();
      resized.observe(this.box().nativeElement);
      this.draw(this.layout());
      this.light(this.selected());
    });
    effect(() => {
      const layout = this.layout();
      if (this.graph) {
        this.draw(layout);
      }
    });
    effect(() => {
      const key = this.selected();
      if (this.graph) {
        this.light(key);
      }
    });
  }

  protected zoom(by: number): void {
    const g = this.graph!;
    g.zoom({ level: g.zoom() * by, renderedPosition: { x: g.width() / 2, y: g.height() / 2 } });
  }

  protected fit(): void {
    this.graph!.fit(undefined, 28);
  }

  private start(): void {
    const g = (this.graph = cytoscape({
      container: this.box().nativeElement,
      style: this.style(),
      minZoom: 0.15,
      maxZoom: 3,
      autoungrabify: true,
      boxSelectionEnabled: false,
    }));
    g.on('tap', (e) => this.pick.emit(e.target === g || e.target.isEdge() || e.target.hasClass('lane') ? null : e.target.id()));
    g.on('mouseover', 'node[verdict]', (e) => {
      this.box().nativeElement.style.cursor = 'pointer';
      if (!this.selected()) {
        this.light(e.target.id());
      }
    });
    g.on('mouseout', 'node[verdict]', () => {
      this.box().nativeElement.style.cursor = '';
      if (!this.selected()) {
        this.light(null);
      }
    });
  }

  private draw(layout: Layout): void {
    const elements: ElementDefinition[] = [
      ...layout.lanes.map((l) => ({
        data: { id: `lane ${l.title}`, label: l.title, width: 200 },
        position: { x: l.x + 100, y: -44 },
        classes: 'lane',
        selectable: false,
      })),
      ...layout.placed.map((p) => ({
        data: { id: p.node.key, label: p.node.label, verdict: p.node.verdict ?? 'NONE', width: p.width, room: `${p.width - 40}px`, part: Number(['PROJECT', 'SERVICE', 'MODULE'].includes(p.node.kind)) },
        position: { x: p.x, y: p.y },
      })),
      ...layout.edges.map((e) => ({ data: { id: `${e.from} ${e.link} ${e.to}`, source: e.from, target: e.to, link: e.link } })),
    ];
    const now = layout.placed.map((p) => `${p.node.key} ${p.x} ${p.y}`).join('\n');
    this.graph!.batch(() => {
      this.graph!.elements().remove();
      this.graph!.add(elements);
    });
    if (now !== this.drawn) {
      this.drawn = now;
      this.fit();
    }
    this.light(this.selected());
  }

  /** Brings one node, all that leans on it and all that it leans on to the front. */
  private light(key: string | null): void {
    const g = this.graph!;
    g.batch(() => {
      g.elements().removeClass('faint lit chosen');
      if (!key || g.getElementById(key).empty()) {
        return;
      }
      const { above, below } = reach(this.layout().edges, key);
      const upper = new Set([key, ...above]);
      g.elements('node[verdict]').forEach((n) => {
        n.addClass(n.id() === key ? 'chosen' : upper.has(n.id()) || below.has(n.id()) ? 'lit' : 'faint');
      });
      g.edges().forEach((e) => {
        const [from, to] = [e.source().id(), e.target().id()];
        const kept = (upper.has(from) && upper.has(to)) || from === key || to === key;
        e.addClass(kept ? 'lit' : 'faint');
      });
    });
  }

  private style(): StylesheetJson {
    const ink = this.color('--ink');
    const glyph = (v: Verdict) =>
      'data:image/svg+xml;utf8,' +
      encodeURIComponent(`<svg xmlns="http://www.w3.org/2000/svg" width="24" height="24" viewBox="0 0 12 12"><path fill-rule="evenodd" fill="${this.color('--' + v.toLowerCase())}" d="${SHAPES[v]}"/></svg>`);
    return [
      {
        selector: 'node',
        style: {
          shape: 'round-rectangle',
          width: 'data(width)',
          height: NODE_HEIGHT,
          'background-color': this.color('--surface'),
          'border-width': 1,
          'border-color': this.color('--line'),
          label: 'data(label)',
          color: ink,
          'font-family': 'IBM Plex Sans, sans-serif',
          'font-size': 14,
          'text-valign': 'center',
          'text-halign': 'center',
          'text-wrap': 'ellipsis',
          'text-max-width': '160px',
          'text-margin-x': 9,
        },
      },
      { selector: 'node[room]', style: { 'text-max-width': 'data(room)' } },
      ...VERDICTS.map((v) => ({
        selector: `node[verdict = "${v}"]`,
        style: { 'background-image': glyph(v), 'background-width': 11, 'background-height': 11, 'background-position-x': 11, 'background-position-y': '50%' },
      })),
      { selector: 'node[part = 1]', style: { 'border-color': this.color('--edge'), 'font-weight': 600 } },
      {
        selector: '.lane',
        style: { 'background-opacity': 0, 'border-width': 0, color: this.color('--quiet'), 'font-size': 15, 'font-weight': 600, 'text-margin-x': 0, 'text-halign': 'center', events: 'no' },
      },
      { selector: 'edge', style: { width: 1, 'line-color': this.color('--edge'), opacity: 0.28, 'curve-style': 'straight', events: 'no' } },
      { selector: 'edge[link = "DEPENDS_ON"]', style: { 'curve-style': 'unbundled-bezier', 'control-point-distances': [28], 'control-point-weights': [0.5] } },
      { selector: '.faint', style: { opacity: 0.18 } },
      { selector: 'edge.faint', style: { opacity: 0.04 } },
      { selector: 'edge.lit', style: { width: 1.6, 'line-color': ink, opacity: 0.75, 'z-index': 5 } },
      { selector: '.chosen', style: { 'border-width': 2, 'border-color': ink } },
    ] as StylesheetJson;
  }

  /** The canvas needs plain colours, and light-dark() only becomes one once an element wears it. */
  private color(name: string): string {
    const box = this.box().nativeElement;
    box.style.color = `var(${name})`;
    const color = getComputedStyle(box).color;
    box.style.color = '';
    return color;
  }
}
