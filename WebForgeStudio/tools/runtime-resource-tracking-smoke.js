const fs = require('node:fs');
const vm = require('node:vm');
const assert = require('node:assert/strict');

const source = fs.readFileSync('app/src/main/java/dev/webforge/studio/MainActivity.kt', 'utf8');
const start = source.indexOf('view?.evaluateJavascript("""');
const end = source.indexOf('""".trimIndent(), null)', start);
assert(start >= 0 && end > start, 'WebView instrumentation block not found');
const block = source.slice(start, end);
const scriptStart = block.indexOf('(function(){');
const scriptEnd = block.lastIndexOf('})();');
assert(scriptStart >= 0 && scriptEnd > scriptStart, 'Instrumentation IIFE not found');
const script = block.slice(scriptStart, scriptEnd + 4);

const events = [];
let performanceCallback;
let mutationCallback;
const observedRoots = [];
const fakeDocument = {
  baseURI: 'https://site.example/app/',
  documentElement: { nodeType: 1, querySelectorAll: () => [] },
  querySelectorAll: () => [],
  addEventListener: () => {}
};
class FakePerformanceObserver {
  constructor(callback) { performanceCallback = callback; }
  observe() {}
}
class FakeMutationObserver {
  constructor(callback) { mutationCallback = callback; }
  observe(root) { observedRoots.push(root); }
}
class FakeElement {
  attachShadow(init) { return { nodeType: 11, querySelectorAll: () => [], host: this, mode: init.mode }; }
}
class FakeXHR {
  open() {}
  send() {}
  addEventListener() {}
  getResponseHeader() { return null; }
}
const fakeWindow = {
  fetch: () => Promise.resolve({ status: 200, headers: { get: () => null } }),
  XMLHttpRequest: FakeXHR
};
const context = {
  window: fakeWindow,
  document: fakeDocument,
  location: { href: 'https://site.example/app/' },
  performance: { now: () => 10, getEntriesByType: () => [{ name: 'https://cdn.example/initial.css' }] },
  PerformanceObserver: FakePerformanceObserver,
  MutationObserver: FakeMutationObserver,
  Element: FakeElement,
  XMLHttpRequest: FakeXHR,
  URL,
  Set,
  WebForgeBridge: {
    resource: value => events.push(JSON.parse(value)),
    network: () => {},
    element: () => {}
  },
  CSS: { escape: value => value }
};
vm.runInNewContext(script, context);
assert(events.some(e => e.url === 'https://cdn.example/initial.css'), 'initial Performance entries should be discovered');
assert(events.some(e => e.url === 'https://cdn.example/initial.css' && e.page === 'https://site.example/app/'), 'discovery events should retain their originating page URL');

performanceCallback({ getEntries: () => [{ name: 'https://cdn.example/later.js' }] });
assert(events.some(e => e.url === 'https://cdn.example/later.js'), 'PerformanceObserver should discover later resources');
performanceCallback({ getEntries: () => [{ name: 'https://cdn.example/fragmented.png#section' }] });
assert(fakeWindow.__wfRequests.includes('https://cdn.example/fragmented.png'), 'resource fragments should be stripped during normalization');
assert(!fakeWindow.__wfRequests.some(url => url.includes('#')), 'normalized resource URLs should not retain fragments');

const dynamicImage = {
  nodeType: 1, tagName: 'IMG',
  getAttribute: key => key === 'src' ? '/images/dynamic.webp' : null,
  hasAttribute: () => false,
  querySelectorAll: () => []
};
mutationCallback([{ type: 'childList', addedNodes: [dynamicImage] }]);
assert(events.some(e => e.url === 'https://site.example/images/dynamic.webp'), 'MutationObserver should discover inserted image URLs');

const styledNode = {
  nodeType: 1, tagName: 'DIV',
  getAttribute: key => key === 'style' ? "background-image:url('/images/bg.webp')" : null,
  hasAttribute: key => key === 'style',
  querySelectorAll: () => []
};
mutationCallback([{ type: 'attributes', target: styledNode }]);
assert(events.some(e => e.url === 'https://site.example/images/bg.webp'), 'MutationObserver should discover CSS url() in changed inline styles');

const shadowHost = new FakeElement();
const shadowRoot = shadowHost.attachShadow({ mode: 'open' });
assert(observedRoots.includes(shadowRoot), 'open shadow roots should receive a mutation observer');
const shadowImage = { nodeType: 1, tagName: 'IMG', getAttribute: key => key === 'src' ? '/shadow/asset.png' : null, hasAttribute: () => false, querySelectorAll: () => [] };
mutationCallback([{ type: 'childList', addedNodes: [shadowImage] }]);
assert(events.some(e => e.url === 'https://site.example/shadow/asset.png'), 'resources inserted into open shadow roots should be discovered');

performanceCallback({ getEntries: () => Array.from({ length: 2600 }, (_, i) => ({ name: `https://cdn.example/bulk-${i}.png` })) });
assert(fakeWindow.__wfRequests.length <= 2500, 'runtime URL queue must stay bounded after bulk discoveries');
assert(!fakeWindow.__wfSeen.has('https://cdn.example/initial.css'), 'dedupe set should evict URLs removed from the bounded queue');
assert(fakeWindow.__wfRequests.every(url => !url.includes('#')), 'resource fragments should be removed before deduplication');

fakeWindow.fetch('/api/runtime-data').then(() => {
  assert(events.some(e => e.url === 'https://site.example/api/runtime-data'), 'fetch wrapper should discover dynamic fetch URL');
  const xhr = new fakeWindow.XMLHttpRequest();
  xhr.open('GET', '/api/xhr-data');
  assert(events.some(e => e.url === 'https://site.example/api/xhr-data'), 'XHR open should discover dynamic XHR URL');
  assert(fakeWindow.__wfRequests.length <= 2500, 'runtime URL queue must stay bounded');
  console.log(`PASS: ${events.length} runtime discovery events; Fetch, XHR, PerformanceObserver, DOM insertion, inline CSS and queue bound covered`);
}).catch(error => { console.error(error); process.exitCode = 1; });
