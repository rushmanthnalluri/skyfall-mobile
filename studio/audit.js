// Pure functions shared by the Android viewer and self-contained HTML reports.
function audit(screen) {
  const seen = new Map();
  return screen.nodes.map((node, index) => {
    const base = node.key + ':' + node.role;
    const occurrence = (seen.get(base) || 0) + 1;
    seen.set(base, occurrence);
    const issues = [];
    if (node.role !== 'Scroll area') {
      if (!node.named) issues.push('label');
      if (node.w < 48 || node.h < 48) issues.push('size');
    }
    return { ...node, id: index + 1, match: base + ':' + occurrence, issues };
  });
}

function compareScreens(before, after) {
  if (before.app !== after.app) throw Error('Choose captures of the same app');
  const old = audit(before),
    current = audit(after);
  const difference = (a, b) => {
    const lookup = new Map(b.map((n) => [n.match, n.issues]));
    return a.flatMap((node) =>
      node.issues
        .filter((rule) => !(lookup.get(node.match) || []).includes(rule))
        .map((rule) => ({ node, rule })),
    );
  };
  return { added: difference(current, old), resolved: difference(old, current) };
}

if (typeof module !== 'undefined') module.exports = { audit, compareScreens };
