import { CryptoMap, MapEdge, MapNode, NodeKind, Verdict } from '../model';
import { VERDICTS } from '../words';

export interface Placed {
  node: MapNode;
  width: number;
  x: number;
  y: number;
}

export interface Lane {
  title: string;
  /** Left edge and width of all its columns. */
  x: number;
  width: number;
}

export interface Layout {
  placed: Placed[];
  edges: MapEdge[];
  lanes: Lane[];
}

export const NODE_HEIGHT = 32;
const ROW = 42;
/** Between columns of one lane, and between lanes. */
const SPACE = 10;
const GAP = 58;
const HEADING = 60;

/** Left to right, each lane leans on the next: servers on the parts behind them, parts on keys, everything on algorithms. */
const LANES: { title: string; kinds: NodeKind[]; nodeWidth: number }[] = [
  { title: 'Servers', kinds: ['ENDPOINT'], nodeWidth: 156 },
  { title: 'Services', kinds: ['PROJECT', 'SERVICE'], nodeWidth: 140 },
  { title: 'Modules', kinds: ['MODULE'], nodeWidth: 156 },
  { title: 'Keys and libraries', kinds: ['KEY', 'LIBRARY'], nodeWidth: 190 },
  { title: 'Algorithms', kinds: ['ALGORITHM'], nodeWidth: 204 },
];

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
 * Places every visible node in the lane for its kind. Long lanes are folded into as many columns as make the whole map
 * largest in a space of the given shape.
 *
 * @param aspect the space's width divided by its height
 */
export function arrange(map: CryptoMap, hidden: ReadonlySet<Group>, aspect: number): Layout {
  const nodes = visible(map, hidden);
  const lanes = LANES.map((l) => ({ ...l, nodes: nodes.filter((n) => l.kinds.includes(n.kind)) })).filter((l) => l.nodes.length);
  const rows = bestRows(lanes, aspect);

  const placed: Placed[] = [];
  const drawn: Lane[] = [];
  let x = 0;
  for (const lane of lanes) {
    const columns = Math.ceil(lane.nodes.length / rows);
    const height = Math.ceil(lane.nodes.length / columns);
    lane.nodes.forEach((node, i) => {
      const inColumn = Math.min(height, lane.nodes.length - Math.floor(i / height) * height);
      const top = columns === 1 ? ((rows - inColumn) * ROW) / 2 : ((rows - height) * ROW) / 2;
      placed.push({ node, width: lane.nodeWidth, x: x + Math.floor(i / height) * (lane.nodeWidth + SPACE) + lane.nodeWidth / 2, y: top + (i % height) * ROW });
    });
    const width = columns * (lane.nodeWidth + SPACE) - SPACE;
    drawn.push({ title: lane.title, x, width });
    x += width + GAP;
  }
  const shown = new Set(placed.map((p) => p.node.key));
  return { placed, lanes: drawn, edges: map.edges.filter((e) => shown.has(e.from) && shown.has(e.to)) };
}

function bestRows(lanes: { nodes: MapNode[]; nodeWidth: number }[], aspect: number): number {
  let best = { rows: 1, scale: 0 };
  for (let rows = 1; rows <= Math.max(1, ...lanes.map((l) => l.nodes.length)); rows++) {
    const width = lanes.reduce((sum, l) => sum + Math.ceil(l.nodes.length / rows) * (l.nodeWidth + SPACE) + GAP, 0);
    const scale = Math.min(aspect / width, 1 / (rows * ROW + HEADING));
    if (scale > best.scale) {
      best = { rows, scale };
    }
  }
  return best.rows;
}

function byConcern(a: MapNode, b: MapNode): number {
  return rank(a) - rank(b) || a.label.localeCompare(b.label);
}

function rank(n: MapNode): number {
  return n.verdict ? VERDICTS.indexOf(n.verdict) : VERDICTS.length;
}

export interface Reach {
  /** Everything that leans on the node, however indirectly: what a change to it can affect. */
  above: Set<string>;
  /** What the node itself leans on. */
  below: Set<string>;
}

export function reach(edges: MapEdge[], key: string): Reach {
  const above = new Set<string>();
  const queue = [key];
  while (queue.length) {
    const at = queue.pop()!;
    for (const e of edges) {
      // A server does not lean on the services behind it for its algorithms, but it does stop with them.
      const upper = e.link === 'SERVES' ? e.to : e.from;
      const lower = e.link === 'SERVES' ? e.from : e.to;
      if (lower === at && upper !== key && !above.has(upper)) {
        above.add(upper);
        queue.push(upper);
      }
    }
  }
  const below = new Set(edges.filter((e) => (e.link === 'SERVES' ? e.to : e.from) === key).map((e) => (e.link === 'SERVES' ? e.from : e.to)));
  return { above, below };
}
