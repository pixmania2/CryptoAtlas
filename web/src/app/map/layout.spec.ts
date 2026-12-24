import { CryptoMap, MapNode, NodeKind, Verdict } from '../model';
import { Group, NODE_HEIGHT, arrange, reach } from './layout';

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
        expect(a === b || Math.abs(a.x - b.x) >= (a.width + b.width) / 2 || Math.abs(a.y - b.y) >= NODE_HEIGHT).toBe(true);
      }
    }
  });
});

describe('reach', () => {
  it('finds everything that a certificate change can affect', () => {
    expect([...reach(MAP.edges, 'CN=pay').above].sort()).toEqual(['pay', 'pay:443']);
  });

  it('follows dependencies upwards and stops at what a node uses itself', () => {
    const { above, below } = reach(MAP.edges, 'ledger');
    expect([...above].sort()).toEqual(['pay', 'pay:443']);
    expect([...below]).toEqual(['MD5']);
  });

  it('ends on circular links', () => {
    const edges = [
      { from: 'a', to: 'b', link: 'DEPENDS_ON' as const, findings: [] },
      { from: 'b', to: 'a', link: 'DEPENDS_ON' as const, findings: [] },
    ];
    expect([...reach(edges, 'a').above]).toEqual(['b']);
  });
});
