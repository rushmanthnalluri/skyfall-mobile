const $ = (selector) => document.querySelector(selector);
const native = window.Skyfall;
const original = '<!doctype html>\n' + document.documentElement.outerHTML;
const icons = {
  frame:
    'M3 8V4a1 1 0 011-1h4M16 3h4a1 1 0 011 1v4M3 16v4a1 1 0 001 1h4M16 21h4a1 1 0 001-1v-4M8 8h8v8H8Z',
  stack: 'M2 7l10-5 10 5-10 5zM2 12l10 5 10-5M2 17l10 5 10-5',
  book: 'M12 6C8 3 5 4 2 4v15c4-1 7-1 10 1 3-2 6-2 10-1V4c-4 0-7-1-10 2v14',
  music: 'M9 17V6l12-3v13M9 17a3.5 3 0 11-7 0 3.5 3 0 017 0M21 15a3.5 3 0 11-7 0 3.5 3 0 017 0',
  download: 'M12 3v12m-5-5 5 5 5-5M4 15v5h16v-5',
  plus: 'M5 12h14M12 5v14',
  minus: 'M5 12h14',
  compare: 'M9 5H4v14h5M15 5h5v14h-5M12 2v20',
  phone: 'M7 2h10q2 0 2 2v16q0 2-2 2H7q-2 0-2-2V4q0-2 2-2M11 18h2',
  info: 'M22 12a10 10 0 11-20 0 10 10 0 0120 0M12 11v5m0-9v.2',
  scan: 'M4 7V4h4m8 0h4v3m0 10v3h-4m-8 0H4v-3M2 12h20M8 8v8m8-8v8',
  close: 'M6 6l12 12M18 6 6 18',
  down: 'M5 9l7 7 7-7',
  right: 'M9 5l7 7-7 7',
  more: 'M5 12h.1m6.9 0h.1m6.9 0h.1',
  heart: 'M12 21L3 12C-2 5 7 0 12 7 17 0 26 5 21 12Z',
  prev: 'M5 5v14M19 5 7 12l12 7Z',
  next: 'M19 5v14M5 5l12 7-12 7Z',
  pause: 'M7 5h3v14H7ZM14 5h3v14h-3Z',
  shuffle: 'M3 6h3c6 0 6 12 12 12h3m-3-3 3 3-3 3M3 18h3q2 0 4-3m4-6q2-3 4-3h3m-3-3 3 3-3 3',
  repeat: 'M3 11V9q0-4 4-4h13l-3-3m3 3-3 3m4 5v2q0 4-4 4H4l3 3m-3-3 3-3',
  headphones: 'M3 14v-2a9 9 0 0118 0v2M3 14h4v7H3ZM17 14h4v7h-4Z',
  queue: 'M3 5h18M3 12h12M3 19h9m5-4 5 3-5 3Z',
  label: 'M3 4h9l10 10-8 8L3 11ZM8 8h.2',
  size: 'M9 3H3v6m12-6h6v6M3 15v6h6m12-6v6h-6M9 12h6m-3-3v6',
  pass: 'M4 12l5 5L20 6',
  trash: 'M4 6h16M6 6l1 15h10l1-15M10 3h4M10 10v7m4-7v7',
  folder: 'M3 6V4h6l3 3h9v13H3ZM3 10h18',
};
function icon(name) {
  const fill = ['pause', 'prev', 'next'].includes(name) ? 'currentColor' : 'none';
  return (
    '<svg aria-hidden="true" viewBox="0 0 24 24" fill="' +
    fill +
    '" stroke="currentColor" stroke-width="' +
    (name === 'more' ? 4 : 1.8) +
    '" stroke-linejoin="round" stroke-linecap="round"><path d="' +
    icons[name] +
    '"/></svg>'
  );
}
function decorate(root) {
  root.querySelectorAll('i[data-icon]').forEach((i) => (i.innerHTML = icon(i.dataset.icon)));
}
decorate(document);
const demo = {
  id: 'demo',
  app: 'Pulse Music',
  width: 390,
  height: 820,
  time: 0,
  nodes: [
    [25, 50, 48, 48],
    [329, 56, 36, 36],
    [314, 487, 48, 60],
    [25, 557, 340, 48],
    [26, 653, 36, 36],
    [95, 647, 48, 48],
    [159, 635, 72, 72],
    [247, 647, 48, 48],
    [328, 653, 36, 36],
    [25, 738, 141, 48],
    [317, 738, 48, 48],
  ].map(([x, y, w, h], i) => ({
    x,
    y,
    w,
    h,
    key: 's' + i,
    role: i === 3 ? 'Slider' : 'Button',
    named: ![2, 10].includes(i),
  })),
};
const before = {
  ...demo,
  id: 'before',
  nodes: demo.nodes.map((n, i) => ({ ...n, named: i === 10 || (n.named && ![0, 5, 7].includes(i)) })),
};
const samples = [demo, before];
let archive = embedded && typeof embedded === 'object' ? [embedded] : [];
let current = archive[0] || (embedded === 'before' ? before : demo);
let nodes,
  selected,
  activeTab,
  zoom,
  service = false;
const rules = {
  label: [
    'Missing label',
    'Add a short, unique accessible name that describes the action. Check what TalkBack announces.',
  ],
  size: [
    'Small touch target',
    'Expand the touch area to at least 48 × 48 dp. Add padding or extend the hit region without overlapping nearby controls.',
  ],
  pass: [
    'Passed',
    'No issue was detected by these two checks. Verify focus order, spoken feedback and contrast manually.',
  ],
};
const all = () => archive.concat(samples);
const sample = (c) => samples.includes(c);
const date = (c) =>
  sample(c) ? (c === demo ? 'Now playing' : 'Earlier design') : new Date(c.time).toLocaleString();
const text = (s) => String(s).replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;');
const num = (n) => '#' + String(n.id).padStart(2, '0');
const stat = (value, label, color) =>
  '<div class="stat ' + color + '"><b>' + value + '</b><small>' + label + '</small></div>';
const findings = (list) => list.flatMap((node) => node.issues.map((rule) => ({ node, rule })));
function show(c) {
  current = c;
  nodes = audit(c);
  selected = null;
  activeTab = 'Findings';
  zoom = 1;
  $('h1').textContent = c.app;
  $('#meta').textContent = date(c) + '   ·   ' + c.width + ' × ' + c.height + ' dp';
  $('.appIcon i').innerHTML = icon(sample(c) ? 'music' : 'phone');
  $('#status').textContent = sample(c) ? 'Demo mode' : native ? 'On device' : 'Offline report';
  $('#status').classList.toggle('live', !sample(c));
  $('#screen').innerHTML = sample(c) ? $('#music').innerHTML : '';
  decorate($('#screen'));
  $('#overlay').setAttribute('aria-pressed', 'true');
  $('#stats').innerHTML =
    stat(nodes.length, 'Controls', 'controls') +
    stat(findings(nodes).length, 'Findings', 'size') +
    stat(nodes.filter((n) => !n.issues.length && n.role !== 'Scroll area').length, 'Passed', 'pass');
  renderList();
  draw();
  window.scrollTo(0, 0);
}
function draw() {
  const viewport = $('#viewport');
  const scale =
    Math.min(
      (viewport.clientWidth - 56) / current.width,
      (viewport.clientHeight - 56) / current.height,
    ) * zoom;
  const device = $('#device');
  device.style.width = current.width * scale + 'px';
  device.style.height = current.height * scale + 'px';
  device.style.borderRadius = Math.min(38, 40 * scale) + 'px';
  if ($('.music')) $('.music').style.transform = 'scale(' + scale + ')';
  const overlay = $('#overlay').getAttribute('aria-pressed') === 'true';
  $('#boxes').innerHTML = '';
  $('#reset').textContent = Math.round(zoom * 100) + '%';
  // Paint large containers first so nested controls stay selectable.
  [...nodes]
    .sort((a, b) => b.w * b.h - a.w * a.h)
    .forEach((n) => {
      const box = document.createElement('button');
      box.style.cssText =
        'left:' +
        n.x * scale +
        'px;top:' +
        n.y * scale +
        'px;width:' +
        n.w * scale +
        'px;height:' +
        n.h * scale +
        'px';
      const kind = n.issues[0] || (n.role === 'Scroll area' ? 'controls' : 'pass');
      box.className = kind + (selected === n.id ? ' selected' : '');
      if (!sample(current)) {
        box.style.background = '#313244';
        if (n.w * scale > 55 && n.h * scale > 20) box.textContent = n.role;
      }
      if (!overlay) {
        if (sample(current)) return;
        box.style.borderColor = '#69697d';
      } else box.innerHTML += '<b>' + n.id + '</b>';
      box.setAttribute(
        'aria-label',
        n.role +
          ' ' +
          num(n) +
          ' · ' +
          (n.issues.map((r) => rules[r][0]).join(', ') || (kind === 'pass' ? 'Passed' : 'Container')),
      );
      box.onclick = () => {
        selected = n.id;
        if (!n.issues.length) activeTab = 'Controls';
        renderList();
        draw();
        $('.row.selected').scrollIntoView({ block: 'nearest' });
      };
      $('#boxes').appendChild(box);
    });
}
function renderList() {
  const issues = findings(nodes);
  const list = $('#results');
  $('#tabs').innerHTML = ['Findings', 'Controls']
    .map(
      (tab, i) =>
        '<button class="' +
        (tab === activeTab ? 'on' : '') +
        '">' +
        tab +
        ' <small>' +
        (i ? nodes.length : issues.length) +
        '</small></button>',
    )
    .join('');
  $('#tabs')
    .querySelectorAll('button')
    .forEach(
      (b, i) =>
        (b.onclick = () => {
          activeTab = i ? 'Controls' : 'Findings';
          selected = null;
          renderList();
          draw();
        }),
    );
  list.innerHTML = current.partial
    ? '<p class="note">Partial scan. The screen exceeded the inspection limit.</p>'
    : '';
  if (activeTab === 'Findings' && !issues.length)
    list.innerHTML +=
      '<p class="note">No findings from the label and target checks. Verify with TalkBack before shipping.</p>';
  const entries =
    activeTab === 'Controls'
      ? nodes.map((node) => ({ node, rule: node.issues[0] || 'pass' }))
      : issues.sort((a, b) => a.rule.localeCompare(b.rule));
  let expanded = false;
  for (const { node: n, rule } of entries) {
    const row = document.createElement('button');
    const open = n.id === selected && !expanded;
    if (open) expanded = true;
    const container = n.role === 'Scroll area';
    const title = activeTab === 'Controls' ? n.role : rules[rule][0];
    const sub =
      activeTab === 'Controls'
        ? container
          ? 'Container'
          : n.issues.length
            ? n.issues.map((r) => rules[r][0]).join(', ')
            : 'Passed'
        : n.role;
    row.className = 'row ' + (container ? 'controls' : rule) + (open ? ' selected' : '');
    row.setAttribute('aria-expanded', open);
    row.innerHTML =
      '<span class="badge"><i>' +
      icon(container ? 'stack' : rule) +
      '</i></span><span class="text"><strong>' +
      title +
      '</strong><span class="sub">' +
      sub +
      ' · ' +
      n.w +
      ' × ' +
      n.h +
      ' dp</span></span><span class="num">' +
      num(n) +
      '</span><i>' +
      icon(open ? 'down' : 'right') +
      '</i>';
    row.onclick = () => {
      selected = open ? null : n.id;
      renderList();
      draw();
      if (!open) {
        if (zoom > 1) $('#boxes .selected').scrollIntoView({ block: 'nearest', inline: 'nearest' });
        $('.detail').scrollIntoView({ block: 'nearest' });
      }
    };
    list.appendChild(row);
    if (open) {
      const detail = document.createElement('div');
      detail.className = 'detail';
      detail.innerHTML =
        (container
          ? 'Scroll containers are excluded from both checks.'
          : (n.issues.length ? n.issues : ['pass']).map((r) => rules[r][1]).join(' ')) +
        '<button>Locate on map</button>';
      detail.querySelector('button').onclick = () => {
        $('#overlay').setAttribute('aria-pressed', 'true');
        draw();
        $('#boxes .selected').scrollIntoView({ block: 'center', inline: 'center' });
      };
      list.appendChild(detail);
    }
  }
}

function modal(title, html) {
  $('#modalTitle').textContent = title;
  $('#body').innerHTML = html;
  $('#body').scrollTop = 0;
  if (!$('dialog').open) $('dialog').showModal();
}
const closeModal = () => $('dialog').close();
$('#close').onclick = closeModal;
$('#home').onclick = () => window.scrollTo(0, 0);
$('#guide').onclick = () =>
  modal(
    'Using Skyfall',
    '<h3>1. Capture a screen</h3><p>On Android, choose New capture, enable Skyfall in Accessibility, then return and start a capture. Switch to a screen you have permission to test and tap Capture. The toolbar closes after two minutes.</p>' +
      '<h3>2. Review controls</h3><p>Tap Review to inspect the map. Select a rectangle or finding for details. Real captures are wireframes. The illustrated Pulse Music screens are examples.</p>' +
      '<h3>3. Check a redesign</h3><p>Capture the same screen twice. Open the latest capture, then choose Compare and select the earlier one.</p>' +
      '<h3>4. Export privately</h3><p>Export saves one offline HTML report. It includes the app identifier, capture time, control geometry, roles, label status and matching keys. Check these before sharing. No screenshot or label text is saved. Skyfall keeps up to 20 captures on this device.</p>',
  );
$('#info').onclick = () =>
  modal(
    'About these checks',
    '<h3>Missing label</h3><p>Checks for a content description, hint, non-editable text or a named static descendant. A named control may still be confusing.</p>' +
      '<h3>Small touch target</h3><p>Flags visible bounds under 48 dp on either axis. Clipping or an extended touch area can affect this result.</p>' +
      '<h3>Reading the totals</h3><p>A control can have two findings. Red takes priority on the map. Scroll-only containers are counted but excluded from both checks. Passed means neither check flagged that control.</p>',
  );
$('#overlay').onclick = () => {
  $('#overlay').setAttribute('aria-pressed', $('#overlay').getAttribute('aria-pressed') !== 'true');
  draw();
};
function magnify(z) {
  zoom = Math.min(3, Math.max(0.75, z));
  draw();
  const vp = $('#viewport');
  vp.scrollLeft = (vp.scrollWidth - vp.clientWidth) / 2;
  vp.scrollTop = (vp.scrollHeight - vp.clientHeight) / 2;
}
$('#bigger').onclick = () => magnify(zoom + 0.25);
$('#smaller').onclick = () => magnify(zoom - 0.25);
$('#reset').onclick = () => magnify(1);

function historyDialog() {
  modal(
    'Captures',
    '<p>' +
      (native
        ? 'The latest 20 captures stay on this device.'
        : 'Opened reports stay in this tab until you reload.') +
      '</p>',
  );
  for (const c of all()) {
    const entry = document.createElement('div');
    entry.className = 'summary';
    entry.innerHTML =
      '<button class="row controls"><span class="badge"><i>' +
      icon(sample(c) ? 'music' : 'phone') +
      '</i></span><span class="text"><strong>' +
      text(c.app) +
      '</strong><span class="sub">' +
      (sample(c) ? 'Demo · ' : '') +
      date(c) +
      '</span></span><i>' +
      icon('right') +
      '</i></button>';
    entry.querySelector('button').onclick = () => {
      closeModal();
      show(c);
    };
    if (!sample(c)) {
      const remove = document.createElement('button');
      remove.className = 'danger';
      remove.setAttribute('aria-label', 'Remove capture');
      remove.innerHTML = '<i>' + icon('trash') + '</i>';
      remove.onclick = () => {
        modal(
          'Remove capture?',
          '<p>Remove ' +
            text(c.app) +
            ' · ' +
            date(c) +
            '? Exported files will remain.</p><button class="outline">Remove</button>',
        );
        $('#body button').onclick = () => {
          closeModal();
          if (native) native.deleteCapture(c.id);
          else
            window.syncArchive(
              archive.filter((x) => x !== c),
              false,
            );
        };
      };
      entry.appendChild(remove);
    }
    $('#body').appendChild(entry);
  }
}
$('#history').onclick = historyDialog;
$('#compare').onclick = () => {
  const choices = all().filter((c) => c.app === current.app && c.id !== current.id);
  if (!choices.length)
    return modal('Compare captures', '<p>Capture or open another screen from this app first.</p>');
  modal(
    'Compare captures',
    '<p>Compare ' +
      text(current.app) +
      ' · ' +
      date(current) +
      ' against</p><select aria-label="Baseline">' +
      choices.map((c) => '<option>' + date(c) + '</option>').join('') +
      '</select><div id="diff"></div>',
  );
  function update() {
    const base = choices[$('#body select').selectedIndex];
    const { added, resolved } = compareScreens(base, current);
    $('#diff').innerHTML =
      '<div class="summary">' +
      stat(added.length, 'New', 'label') +
      stat(resolved.length, 'Gone', 'pass') +
      '</div>' +
      [
        ['New', added],
        ['Gone', resolved],
      ]
        .map(([label, items]) =>
          items
            .map(
              ({ node, rule }) =>
                '<div class="row"><span class="text">' +
                label +
                ' · ' +
                rules[rule][0] +
                '</span><span class="num">' +
                num(node) +
                '</span></div>',
            )
            .join(''),
        )
        .join('') +
      '<p>New numbers refer to the current screen. Gone numbers refer to the baseline. Matching uses view IDs or tree paths and occurrence order. A removed or moved control may look like a fix.</p>';
  }
  $('#body select').onchange = update;
  update();
};

function payload(c) {
  return JSON.stringify(sample(c) ? c.id : c).replace(/</g, '\\u003c');
}
$('#export').setAttribute('aria-label', 'Export report');
$('#export').onclick = () => {
  if (native) return native.exportReport(current.id);
  const html = original.replace(
    /const embedded = .*?;\n/,
    () => 'const embedded = ' + payload(current) + ';\n',
  );
  const a = document.createElement('a');
  a.href = URL.createObjectURL(new Blob([html], { type: 'text/html' }));
  a.download = 'Skyfall-' + current.id + '.html';
  a.click();
  setTimeout(() => URL.revokeObjectURL(a.href), 3000);
};

// Read the data record only. Never insert markup or run code from an opened file.
function readReport(raw) {
  const record = raw.match(/const embedded = (.*);\n/);
  if (!record) throw Error();
  const data = JSON.parse(record[1]);
  if (data === 'demo' || data === 'before') return samples.find((c) => c.id === data);
  const valid = (n) => Number.isInteger(n) && n > 0 && n <= 20000;
  if (
    !data ||
    typeof data.id !== 'string' ||
    !/^[0-9a-f-]{36}$/.test(data.id) ||
    typeof data.app !== 'string' ||
    !/^[a-zA-Z0-9._]{1,255}$/.test(data.app) ||
    !Number.isSafeInteger(data.time) ||
    !valid(data.width) ||
    !valid(data.height) ||
    !Array.isArray(data.nodes) ||
    data.nodes.length > 250 ||
    !data.nodes.length
  )
    throw Error();
  const nodes = data.nodes.map(({ x, y, w, h, role, key, named }) => {
    if (
      !valid(w) ||
      !valid(h) ||
      !valid(x + 1) ||
      !valid(y + 1) ||
      x >= data.width ||
      y >= data.height ||
      !['Input', 'Toggle', 'Button', 'Scroll area'].includes(role) ||
      typeof key !== 'string' ||
      !/^[pr][a-f0-9.]{1,240}$/.test(key) ||
      typeof named !== 'boolean'
    )
      throw Error();
    return { x, y, w, h, role, key, named };
  });
  const { id, app, time, width, height } = data;
  return { id, app, time, width, height, nodes, partial: !!data.partial };
}
if (!native) {
  $('#capture').innerHTML = '<i>' + icon('folder') + '</i>Open report';
  $('#capture').onclick = () => {
    const input = document.createElement('input');
    input.type = 'file';
    input.accept = '.html';
    input.onchange = async () => {
      try {
        const file = input.files[0];
        if (file.size > 1000000) throw Error();
        const c = readReport(await file.text());
        if (!sample(c)) archive = [c, ...archive.filter((x) => x.id !== c.id)];
        show(c);
      } catch {
        modal('Cannot open report', '<p>Choose an HTML report exported from Skyfall.</p>');
      }
    };
    input.click();
  };
} else {
  $('#capture').onclick = () => {
    if (!service) return native.begin();
    modal(
      'New capture',
      '<p>Switch to the screen you want to test and tap Capture in the floating toolbar. Tap Review to return. Use Move to reposition the toolbar or Close to cancel.</p><p>Only inspect screens you have permission to test. Control metadata is saved locally.</p><button class="primary">Start inspector</button>',
    );
    $('#body button').onclick = () => {
      closeModal();
      native.begin();
    };
  };
}
window.syncArchive = (items, enabled) => {
  service = enabled;
  const latest = archive[0] && archive[0].id;
  archive = items;
  if ((items.length && latest !== items[0].id) || !all().some((c) => c.id === current.id))
    show(items[0] || demo);
};
window.addEventListener('resize', draw);
show(current);
