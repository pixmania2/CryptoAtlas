import { CryptoMap, MapNode, NodeKind, Verdict } from '../model';
import { Group, arrange, reach } from './layout';

function node(kind: NodeKind, label: string, verdict: Verdict | null = null): MapNode {
  return { key: label, kind, label, detail: '', verdict, findings: [] };
}

const MAP: CryptoMap = {
  nodes: [
    node('ENDPOINT', 'pay:443', 'QUANTUM'),
    node('SERVICE', 'pay', 'WEAK'),
    node('MODULE', 'ledger', 'WEAK'),
    node('MODULE', 'mail', 'OK'),
    node('MODULE', 'docs'),
    node('KEY', 'CN=pay', 'QUANTUM'),
    node('ALGORITHM', 'MD5', 'WEAK'),
    node('ALGORITHM', 'AES', 'OK'),
  ],
  edges: [
    { from: 'pay', to: 'pay:443', link: 'SERVES', findings: [] },
    { from: 'pay', to: 'ledger', link: 'DEPENDS_ON', findings: [] },
    { from: 'pay:443', to: 'CN=pay', link: 'PRESENTS', findings: [] },
    { from: 'pay', to: 'CN=pay', link: 'HOLDS', findings: [] },
    { from: 'ledger', to: 'MD5', link: 'USES', findings: [] },
    { from: 'mail', to: 'AES', link: 'USES', findings: [] },
  ],
};

describe('arrange', () => {
  it('leaves out hidden algorithms and the links to them, but no part with cryptography', () => {
    const layout = arrange(MAP, new Set<Group>(['OK', 'EMPTY']), 1.4);
    const labels = layout.placed.map((p) => p.node.label);
    expect(labels).not.toContain('AES');
    expect(labels).toContain('mail');
    expect(labels).not.toContain('docs');
    expect(layout.edges.some((e) => e.to === 'AES')).toBe(false);
  });

  it('never puts two nodes on top of each other, however many there are', () => {
    const kinds: NodeKind[] = ['ENDPOINT', 'SERVICE', 'MODULE', 'KEY', 'LIBRARY', 'ALGORITHM'];
    const nodes = Array.from({ length: 400 }, (_, i) => node(kinds[i % 7 % 6], `n${i}`, 'OK'));
    const { placed } = arrange({ nodes, edges: [] }, new Set(), 1.4);
    expect(placed.length).toBe(400);
    for (const a of placed) {
      for (const b of placed) {
        expect(a === b || Math.hypot(...a.at.map((x, k) => x - b.at[k])) > (a.size + b.size) / 2).toBe(true);
      }
    }
  });
});

describe('floors', () => {
  it('stands everything above what it leans on, and algorithms on the ground of their verdict', () => {
    const { placed, plates } = arrange(MAP, new Set(), 1.4);
    const height = (label: string) => placed.find((p) => p.node.label === label)!.at[1];
    expect(height('pay:443')).toBeGreaterThan(height('pay'));
    expect(height('pay')).toBeGreaterThan(height('ledger'));
    expect(height('ledger')).toBeGreaterThan(height('CN=pay'));
    expect(height('MD5')).toBe(0);
    for (const p of placed) {
      const ground = plates.filter((g) => g.at[1] === p.at[1] && Math.abs(g.at[0] - p.at[0]) < g.width / 2 && Math.abs(g.at[2] - p.at[2]) < g.depth / 2);
      expect(ground.length).toBe(1);
      expect(ground[0].verdict).toBe(p.node.kind === 'ALGORITHM' ? p.node.verdict : null);
    }
  });
});

describe('reach', () => {
  it('finds everything that a certificate change can affect', () => {
    expect([...reach(MAP.edges, 'CN=pay').above.keys()].sort()).toEqual(['pay', 'pay:443']);
  });

  it('follows dependencies upwards and stops at what a node uses itself', () => {
    const { above, below } = reach(MAP.edges, 'ledger');
    expect([...above.keys()].sort()).toEqual(['pay', 'pay:443']);
    expect([...below]).toEqual(['MD5']);
  });

  it('counts the links between, along the shortest way', () => {
    expect(Object.fromEntries(reach(MAP.edges, 'MD5').above)).toEqual({ ledger: 1, pay: 2, 'pay:443': 3 });
    expect(reach(MAP.edges, 'CN=pay').above.get('pay:443')).toBe(1);
  });

  it('ends on circular links', () => {
    const edges = [
      { from: 'a', to: 'b', link: 'DEPENDS_ON' as const, findings: [] },
      { from: 'b', to: 'a', link: 'DEPENDS_ON' as const, findings: [] },
    ];
    expect([...reach(edges, 'a').above.keys()]).toEqual(['b']);
  });
});
