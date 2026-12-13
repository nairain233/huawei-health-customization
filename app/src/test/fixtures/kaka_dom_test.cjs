const fs = require('node:fs');
const vm = require('node:vm');
const assert = require('node:assert/strict');
const source = fs.readFileSync(process.argv[2], 'utf8').split('"""')[1];
let now = 1000000;
const context = {
  location: { origin: 'https://health.huawei.com' },
  window: {},
  getComputedStyle: () => ({ visibility: 'visible', pointerEvents: 'auto' }),
  setTimeout: () => 1,
  clearTimeout: () => {},
  Date: { now: () => now },
};
class Element {
  constructor(label = '', children = []) {
    this.label = label;
    this.children = children;
    for (const c of children) c.parentElement = this;
    this.clicks = 0;
  }
  get innerText() { return this.label || this.children.map(c => c.innerText).filter(Boolean).join('\n'); }
  getClientRects() { return [1]; }
  closest() { return null; }
  querySelectorAll() { return this.children.flatMap(c => [c, ...c.querySelectorAll()]); }
  contains(node) { return node === this || this.querySelectorAll().includes(node); }
  click() { this.clicks++; this.onClick?.(); }
}
context.HTMLElement = Element;
const listeners = new Map();
context.document = {
  hidden: false,
  addEventListener(kind, f) { listeners.set(kind, f); },
  removeEventListener(kind, f) { if (listeners.get(kind) === f) listeners.delete(kind); },
};
const el = (label, ...children) => new Element(label, children);
const scale = '华为智能体脂秤 3 蓝牙版';
const cable = '华为6A数据线 1m';
const model = (card, name, cost, remainingMillis) => {
  card.__vue__ = { $props: { data: { name, currentPrice: cost, startTime: now + remainingMillis,
    endTime: now + 86400000, progress: 0 } } };
  return card;
};
const selectable = (name, cost, countdown) => model(el('', el('', el(name), el('', el('兑换须知')), el(String(cost)),
  el('', ...countdown.map(part => el(part))))), name, cost, 29787000);
const terms = () => el('', el('兑换须知'));
const body = (...cards) => { context.document.body = el('', el('', ...cards)); };
function run(action, title = scale, cost = 12900) {
  const script = source
    .replace('\${JSONObject.quote(origin)}', JSON.stringify(context.location.origin))
    .replace('\${JSONObject.quote(action)}', JSON.stringify(action))
    .replace('\${JSONObject.quote(title)}', JSON.stringify(title))
    .replace('$cost', String(cost));
  return JSON.parse(JSON.stringify(vm.runInNewContext(script, context)));
}
const counted = selectable(scale, 12900, ['08', ':', '16', ':', '27']);
const other = selectable(cable, 6900, ['08:16:27']);
body(counted, other);
assert.deepEqual(run('list'), [{ title: scale, cost: 12900, seconds: 29787, remainingMillis: 29787000, precise: true },
  { title: cable, cost: 6900, seconds: 29787, remainingMillis: 29787000, precise: true }]);
assert.equal(run('open'), 29787000);
assert.equal(run('open', scale, 13000), 'missing');
const redeem = el('立即兑换');
const card = model(el('', el(scale), terms(), el('12900'), redeem), scale, 12900, -1);
body(card, other);
assert.equal(run('open'), 'opened');
assert.equal(redeem.clicks, 1);
assert.equal(run('open'), 'mismatch');
assert.equal(run('verify', scale, 13000), 'stopped');
assert.equal(run('verify'), 'verified');
assert.equal(run('verify'), 'stopped');
assert.equal(run('open'), 'opened');
listeners.get('pointerdown')({ isTrusted: true });
assert.equal(run('verify'), 'stopped');
body(card, model(el('', el(scale), terms(), el('12900'), el('立即兑换')), scale, 12900, -1));
assert.equal(run('open'), 'missing');
run('stop');
body(el('', el(scale), terms(), el('12900'), el('立即兑换')));
assert.equal(run('open'), 'imprecise');
body(card);
card.__vue__.$props.data.progress = 100;
assert.equal(run('open'), 'sold-out');
card.__vue__.$props.data.progress = 0;
card.__vue__.$props.data.startTime = now + 35;
assert.equal(run('open'), 35);
assert.equal(redeem.clicks, 2);
card.__vue__.$props.data.startTime = now - 1;
assert.equal(run('open'), 'opened');
card.__vue__.$props.data.currentPrice = 13000;
assert.equal(run('verify'), 'mismatch');
console.log('Passed: precise model timing, no early clicks, price isolation, user cancellation, ambiguity, missing precision, stock state and fresh confirmation checks.');
