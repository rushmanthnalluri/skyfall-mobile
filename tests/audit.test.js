const { test } = require('node:test');
const assert = require('node:assert/strict');
const { audit, compareScreens } = require('../studio/audit');

const button = { key: 'p0', role: 'Button', named: true, w: 48, h: 48 };
const screen = (...nodes) => ({ app: 'sample', nodes });

test('48 dp is inclusive, either axis can fail', () => {
  const findings = audit(screen(button, { ...button, w: 47 }, { ...button, h: 47 }));
  assert.deepEqual(
    findings.map((n) => n.issues),
    [[], ['size'], ['size']],
  );
});
test('a control can have two findings, a scroll container has none', () => {
  const small = { ...button, named: false, w: 32 };
  const nodes = audit(screen(small, { ...small, role: 'Scroll area' }));
  assert.deepEqual(
    nodes.map((n) => n.issues),
    [['label', 'size'], []],
  );
});
test('shifting a control leaves its identity intact', () => {
  const old = { ...button, named: false, x: 3 };
  const changes = compareScreens(screen(old), screen({ ...old, x: 36 }));
  assert.deepEqual(changes, { added: [], resolved: [] });
});
test('duplicate view IDs stay distinct by occurrence', () => {
  const old = screen({ ...button, named: false }, button);
  const changes = compareScreens(old, screen(button, { ...button, h: 30 }));
  assert.equal(changes.added[0].node.id, 2);
  assert.equal(changes.resolved[0].node.id, 1);
});
test('different packages cannot be compared', () => {
  assert.throws(() => compareScreens(screen(), { app: 'different', nodes: [] }));
});
