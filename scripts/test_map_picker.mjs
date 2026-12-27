import fs from 'node:fs';
import path from 'node:path';
import vm from 'node:vm';
import assert from 'node:assert/strict';

const htmlPath = path.resolve('app/src/main/assets/map_picker.html');
const html = fs.readFileSync(htmlPath, 'utf8');
const scriptMatch = html.match(/<script>([\s\S]*?)<\/script>/);
assert.ok(scriptMatch, 'Inline script tag must exist in map_picker.html');

const fills = [];
const routes = [];
const markers = [];
const strokes = [];
const darkScheme = {
  matches: false,
  addEventListener(type, fn) { if (type === 'change') this.toggle = fn; }
};
const notified = [];
const imgSrcs = [];
const listeners = {};
const events = {};
const frames = new Map();
const timers = new Map();
const zooms = [];
const images = [];
let serial = 0;
let projections = 0;
const measuredMath = Object.create(Math);
measuredMath.log = n => { projections++; return Math.log(n); };

function draw() {
  const pending = [...frames.values()];
  frames.clear();
  pending.forEach(cb => cb());
  assert.equal(frames.size, 0, 'Rendering must go idle without animation or tile changes');
}

function retry() {
  const pending = [...timers.values()];
  timers.clear();
  pending.forEach(cb => cb());
}

function liveImages() { return images.filter(image => image.src); }

function makeEl(id = '') {
  return {
    id,
    textContent: '',
    hidden: true,
    classList: { add() {}, remove() {} },
    getContext() {
      return {
        setTransform() {}, fillRect() { fills.push(this.fillStyle); }, strokeRect() {}, beginPath() {},
        moveTo() {}, lineTo() {}, stroke() { strokes.push(this.strokeStyle); }, save() {}, restore() {},
        setLineDash() {}, arc() {}, fill() {}, fillText(text) { markers.push(text); }, drawImage() {}
      };
    },
    getBoundingClientRect() { return { width: 412, height: 915, left: 0, top: 0 }; },
    addEventListener(type, fn) {
      listeners[type] = listeners[type] || [];
      listeners[type].push(fn);
    },
    getAttribute(name) { return this[name]; },
    setAttribute(name, value) { this[name] = value; },
    setPointerCapture() {}
  };
}

const elements = {
  mapCanvas: makeEl('mapCanvas'),
  crosshair: makeEl('crosshair'),
  zoomBadge: makeEl('zoomBadge'),
  coordsLive: makeEl('coordsLive'),
  attributionBadge: makeEl('attributionBadge'),
  tileRetryPill: makeEl('tileRetryPill')
};

const cityBar = makeEl();
const cities = Array.from(html.matchAll(/class="city-btn"[^>]*>([^<]+)/g),
  ([, name]) => Object.assign(makeEl(), { textContent: name }));
const zoomButtons = Array.from(html.matchAll(/class="zoom-btn" aria-label="([^"]+)"/g),
  ([, label]) => Object.assign(makeEl(), { 'aria-label': label }));
elements.mapCanvas['aria-label'] = html.match(/id="mapCanvas"[^>]*aria-label="([^"]+)"/)[1];
elements.tileRetryPill.textContent = html.match(/id="tileRetryPill"[^>]*>([^<]+)/)[1];
cityBar['aria-label'] = html.match(/class="city-bar"[^>]*aria-label="([^"]+)"/)[1];

class FakeImage {
  constructor() { this._src = ''; this.naturalWidth = 256; images.push(this); }
  removeAttribute(name) { if (name === 'src') this._src = ''; }
  set src(val) { this._src = val; imgSrcs.push(val); }
  get src() { return this._src; }
}

const rootClasses = new Set();
const sandbox = {
  console,
  Math: measuredMath,
  Number,
  Map,
  Array,
  String,
  Boolean,
  RegExp,
  setTimeout(cb, delay) {
    assert.equal(delay, 1200);
    timers.set(++serial, cb);
    return serial;
  },
  clearTimeout: id => timers.delete(id),
  requestAnimationFrame(cb) { frames.set(++serial, cb); return serial; },
  cancelAnimationFrame: id => frames.delete(id),
  devicePixelRatio: 2,
  innerWidth: 412,
  innerHeight: 915,
  Image: FakeImage,
  document: {
    documentElement: {
      classList: {
        toggle(name, force) {
          const on = force === undefined ? !rootClasses.has(name) : Boolean(force);
          if (on) rootClasses.add(name);
          else rootClasses.delete(name);
          return on;
        },
        contains(name) { return rootClasses.has(name); }
      }
    },
    title: html.match(/<title>([^<]+)<\/title>/)[1],
    querySelector: () => cityBar,
    querySelectorAll: name => name === '.city-btn' ? cities : zoomButtons,
    getElementById: (id) => elements[id] || makeEl(id)
  },
  window: {
    matchMedia: query => query === '(prefers-color-scheme: dark)' ? darkScheme : null,
    innerWidth: 412,
    innerHeight: 915,
    devicePixelRatio: 2,
    addEventListener(name, cb) { events[name] = cb; },
    AndroidBridge: {
      onCenterChanged(lat, lng, crs) { notified.push({ lat, lng, crs }); },
      onRouteChanged(encoded) { routes.push(encoded); },
      onZoomChanged(zoom) { zooms.push(zoom); }
    }
  }
};
sandbox.globalThis = sandbox;
sandbox.window.window = sandbox.window;
vm.createContext(sandbox);
vm.runInContext(scriptMatch[1], sandbox);
draw();
assert.equal(images.length, 0, "Wait for the native center before requesting tiles");

// Theme and language must not trigger coordinate callbacks or change the tile source.
assert.match(html, /@media \(prefers-color-scheme: dark\)[\s\S]*\.attribution-badge/);
assert.match(html, /@media \(prefers-reduced-motion: reduce\)/);
assert.ok(fills.includes('#f0fdfa'));
const initialRequests = imgSrcs.length;
darkScheme.matches = true;
darkScheme.toggle();
draw();
assert.equal(fills.at(-1), '#12282f');
darkScheme.matches = false;
darkScheme.toggle();
draw();
assert.equal(fills.at(-1), '#f0fdfa');
sandbox.window.useEnglish();
assert.equal(sandbox.document.documentElement.lang, 'en');
assert.match(elements.mapCanvas['aria-label'], /arrow keys/);
assert.equal(elements.attributionBadge.textContent, '© OpenStreetMap contributors (ODbL)');
assert.equal(imgSrcs.length, initialRequests);
assert.equal(cities[0].textContent, 'Beijing');
assert.equal(zoomButtons[1]['aria-label'], 'Zoom out');
assert.equal(elements.tileRetryPill.textContent, 'Tiles unavailable · Retry');
sandbox.window.useEnglish(false);
assert.equal(sandbox.document.documentElement.lang, 'zh-CN');
assert.equal(sandbox.document.title, '地图选点');
assert.match(elements.mapCanvas['aria-label'], /方向键/);
assert.equal(cityBar['aria-label'], '快捷城市跳转');
assert.equal(cities[0].textContent, '北京');
assert.equal(zoomButtons[1]['aria-label'], '缩小地图');
assert.match(elements.tileRetryPill.textContent, /点击重试/);
sandbox.window.useEnglish();

// 1. Must NOT auto-call AndroidBridge.onCenterChanged on initial load (native drives initial center).
assert.equal(notified.length, 0, 'Initial load should not emit hardcoded Shanghai center');

// 2. Set custom GCJ-02 tile source and verify center conversion + {s} letter subdomains.
sandbox.window.setCenterFromAndroid(31.230416, 121.473701, 'WGS84');
const initWgs = notified.at(-1);
assert.equal(initWgs.crs, 'WGS84');

imgSrcs.length = 0;
sandbox.window.setCustomTileTemplate('https://{s}.tiles.example.com/{z}/{x}/{y}.png', 'GCJ02');
sandbox.window.setTileLayer('custom');
const gcjAfterSwitch = notified.at(-1);
assert.equal(elements.attributionBadge.textContent, 'Custom tile source');
assert.equal(gcjAfterSwitch.crs, 'GCJ02');
assert.ok(Math.abs(gcjAfterSwitch.lat - initWgs.lat) > 1e-4, 'Switching WGS84 -> GCJ02 should convert center');

draw();
const customHit = imgSrcs.find((u) => u.includes('tiles.example.com'));
assert.ok(customHit, 'Custom tile URL should be requested');
assert.match(customHit, /^https:\/\/[abc]\.tiles\.example\.com\//, 'Default {s} should pick a/b/c subdomain');

// 3. Clearing custom template back to OSM must convert GCJ02 -> WGS84 back near origin.
sandbox.window.setCustomTileTemplate('', 'WGS84');
const restoredWgs = notified.at(-1);
assert.equal(restoredWgs.crs, 'WGS84');
assert.ok(Math.abs(restoredWgs.lat - initWgs.lat) < 1e-5, 'Clearing custom GCJ02 source should reconvert center back to WGS84');
assert.ok(Math.abs(restoredWgs.lng - initWgs.lng) < 1e-5, 'Clearing custom GCJ02 source should reconvert lng back to WGS84');

// 4. Changing custom template CRS while staying on custom layer should reconvert center and clear custom cache.
sandbox.window.setCustomTileTemplate('https://amap-mirror.example.com/{s}/{z}/{x}/{y}.png', 'GCJ02');
sandbox.window.setTileLayer('custom');
const gcjNow = notified.at(-1);
imgSrcs.length = 0;
sandbox.window.setCustomTileTemplate('https://alt.example.com/{z}/{x}/{y}.png', 'WGS84');
draw();
const wgsNow = notified.at(-1);
assert.equal(wgsNow.crs, 'WGS84');
assert.ok(Math.abs(wgsNow.lat - gcjNow.lat) > 1e-4, 'Changing custom CRS GCJ02 -> WGS84 must reconvert center');
assert.ok(imgSrcs.some((u) => u.includes('alt.example.com')), 'Custom cache must be cleared so new template loads');

// 5. Numeric {s} template for AMap-style hosts
imgSrcs.length = 0;
sandbox.window.setCustomTileTemplate('https://webrd0{s}.is.autonavi.example.com/{z}/{x}/{y}.png', 'GCJ02');
draw();
assert.ok(imgSrcs.some((u) => /webrd0[1-4]\.is\.autonavi\.example\.com/.test(u)), 'Numeric host pattern should use 1..4');

// 6. Route drawing is opt-in, preserves the center, and always sends WGS-84 points.
const map = sandbox.window;
function tap(x, y) {
  const event = { pointerId: 1, clientX: x, clientY: y };
  listeners.pointerdown[0](event);
  listeners.pointerup[0](event);
}
tap(206, 457.5);
assert.equal(routes.length, 0);
map.startRouteDrawing('');
assert.equal(elements.crosshair.hidden, true);
assert.equal(routes.at(-1), '');
const beforeTaps = notified.length;
tap(206, 457.5);
const first = routes.at(-1);
const [lat, lng] = first.split(',').map(Number);
assert.ok(Math.abs(lat - initWgs.lat) < 1e-5 && Math.abs(lng - initWgs.lng) < 1e-5);
tap(256, 457.5);
const two = routes.at(-1);
assert.equal(two.split('\n').length, 2);
assert.equal(notified.length, beforeTaps);
draw();
assert.deepEqual(markers.slice(-2), ['1', '2']);
assert.equal(strokes.at(-1), '#0f766e');
darkScheme.matches = true;
darkScheme.toggle();
draw();
assert.equal(strokes.at(-1), '#5eead4');
map.setTileLayer('osm');
map.undoRoutePoint();
assert.equal(routes.at(-1), first);
map.clearRoute();
assert.equal(routes.at(-1), '');
map.startRouteDrawing(two + '\nNaN,0\n-95,0\n1,Infinity\n1,');
assert.equal(routes.at(-1), two);
map.startRouteDrawing(Array(2001).fill('0,0').join('\n'));
tap(100, 300);
assert.equal(routes.at(-1).split('\n').length, 2000);
assert.equal(elements.attributionBadge.textContent, '© OpenStreetMap contributors (ODbL)');

// 7. Dense routes retain every point, with decluttered labels and cached projections on pan.
map.setCenterFromAndroid(0, 0, 'WGS84');
markers.length = 0;
projections = 0;
draw();
assert.ok(projections >= 2000);
assert.deepEqual(markers, ['1', '2000']);
const beforePan = notified.length;
const pointer = (id, x, y) => ({ pointerId: id, clientX: x, clientY: y });
listeners.pointerdown[0](pointer(1, 200, 400));
for (let i = 1; i <= 40; i++) listeners.pointermove[0](pointer(1, 200 + i, 400));
assert.equal(frames.size, 1);
assert.equal(notified.length, beforePan);
projections = 0;
draw();
assert.ok(projections < 5, 'Pan should reuse projected waypoints');
assert.equal(notified.length, beforePan + 1);
listeners.pointerup[0](pointer(1, 240, 400));
assert.equal(notified.length, beforePan + 1);
map.clearRoute();
markers.length = 0;
draw();
assert.deepEqual(markers, []);
assert.equal(routes.at(-1), '');
map.startRouteDrawing('0,179.999\n0,-179.999');
map.setCenterFromAndroid(0, 180, 'WGS84');
draw();
assert.deepEqual(markers, ['1', '2'], 'Both sides of the date line should be visible');
map.undoRoutePoint();
markers.length = 0;
draw();
assert.deepEqual(markers, ['1']);
map.clearRoute();

// 8. Bounds, malformed input, pointer cancellation and pinch cannot corrupt zoom or insert taps.
map.setZoomFromAndroid(-99);
assert.match(elements.zoomBadge.textContent, /^Z3 /);
map.changeZoom(-1);
assert.deepEqual(zooms, []);
map.changeZoom(100);
map.changeZoom(1);
map.changeZoom(NaN);
map.changeZoom(Infinity);
map.setZoomFromAndroid(NaN);
assert.match(elements.zoomBadge.textContent, /^Z18 /);
assert.deepEqual(zooms, [18]);
map.setZoomFromAndroid(50);
map.changeZoom(-100);
assert.deepEqual(zooms, [18, 3]);
const beforePinch = routes.length;
listeners.pointerdown[0](pointer(1, 10, 50));
listeners.pointercancel[0](pointer(1, 10, 50));
listeners.pointerup[0](pointer(1, 10, 50));
listeners.pointerdown[0](pointer(1, 10, 50));
listeners.pointerdown[0](pointer(2, 40, 50));
listeners.pointermove[0](pointer(2, 90, 50));
listeners.pointerup[0](pointer(1, 10, 50));
listeners.pointerup[0](pointer(2, 90, 50));
assert.equal(zooms.at(-1), 4);
assert.equal(routes.length, beforePinch);
map.setCenterFromAndroid(100, 190, 'WGS84');
assert.ok(notified.at(-1).lat <= 85.051129);
assert.equal(notified.at(-1).lng, -170);
const stable = notified.length;
map.setCenterFromAndroid(NaN, -190, 'WGS84');
map.setCenterFromAndroid(0, Infinity, 'WGS84');
assert.equal(notified.length, stable);

// 9. Failed custom tiles retry once. A manual retry must preserve healthy or pending siblings.
map.setCenterFromAndroid(0, 0, 'WGS84');
map.setZoomFromAndroid(15);
const custom = 'https://retry.example.com/{z}/{x}/{y}?style=plain';
map.setCustomTileTemplate(custom, 'WGS84');
map.setTileLayer('custom');
draw();
const [failed, sibling, pending] = liveImages();
const initialUrl = failed.src;
const initialCount = images.length;
sibling.onload();
failed.onerror();
failed.onerror();
assert.equal(timers.size, 1);
retry();
assert.equal(failed.src, initialUrl + '&_r=1');
failed.onerror();
assert.equal(timers.size, 0);
draw();
assert.equal(elements.tileRetryPill.hidden, false);
map.retryFailedTiles();
draw();
assert.equal(elements.tileRetryPill.hidden, true);
assert.equal(images.length, initialCount + 1);
assert.equal(images.at(-1).src, initialUrl);
assert.ok(sibling.src && pending.src);
map.setCustomTileTemplate(custom, 'WGS84');
assert.equal(frames.size, 0);
assert.equal(images.length, initialCount + 1);
const staleFailure = pending.onerror;
const staleSuccess = pending.onload;
pending.onerror();
assert.equal(timers.size, 1);
map.setCustomTileTemplate('https://new.example.com/{z}/{x}/{y}.png', 'WGS84');
assert.equal(timers.size, 0);
assert.equal(pending.src, '');
draw();
staleFailure();
staleSuccess();
assert.equal(frames.size + timers.size, 0, 'Evicted callbacks cannot schedule work on a new source');

// 10. Revisit one viewport before eviction. Its tiles should outlive less recently used neighbors.
const firstView = liveImages();
firstView.forEach(image => image.onload());
draw();
function visit(index) {
  // Align every viewport to an integer tile boundary at zoom 15.
  map.setCenterFromAndroid(0, index * 16 * 360 / 32768, 'WGS84');
  draw();
  liveImages().forEach(image => image.onload?.());
  draw();
}
visit(1);
const secondView = liveImages().filter(image => !firstView.includes(image));
assert.ok(secondView.length > 0);
const limit = Number(html.match(/const MAX_CACHE = (\d+);/)[1]);
assert.ok(limit <= 260);
for (let i = 2; liveImages().length + firstView.length <= limit && i < 80; i++) visit(i);
const beforeReuse = images.length;
visit(0);
assert.equal(images.length, beforeReuse);
visit(90);
visit(91);
assert.equal(liveImages().length, limit);
assert.ok(firstView.every(image => image.src));
assert.ok(secondView.every(image => !image.src && !image.onerror && !image.onload));
const beforeReload = images.length;
visit(1);
assert.equal(images.length - beforeReload, secondView.length);

// 11. Pausing and leaving release all pending work, including timers and captured gestures.
map.setCenterFromAndroid(0, 120, 'WGS84');
draw();
const loading = images.at(-1);
loading.onerror();
assert.equal(timers.size, 1);
listeners.pointerdown[0](pointer(1, 200, 400));
listeners.pointermove[0](pointer(1, 208, 400));
assert.equal(frames.size, 1);
map.setMapActive(false);
assert.equal(frames.size, 0);
assert.equal(timers.size, 0);
assert.equal(loading.src, '');
const countOnPause = images.length;
events.resize();
darkScheme.toggle();
retry();
draw();
assert.equal(images.length, countOnPause);
map.setMapActive(true);
draw();
assert.ok(images.length > countOnPause);
const resumed = notified.length;
listeners.pointermove[0](pointer(1, 300, 400));
draw();
assert.equal(notified.length, resumed);

// 12. Native dark-mode override toggles html.dark and updates canvas palette.
assert.match(html, /html\.dark #mapCanvas/);
map.setDarkMode(true);
assert.equal(rootClasses.has('dark'), true);
fills.length = 0;
draw();
assert.ok(fills.includes('#091820'));
map.setDarkMode(false);
assert.equal(rootClasses.has('dark'), false);
fills.length = 0;
draw();
assert.ok(fills.includes('#ecfeff'));

events.pagehide();
assert.equal(liveImages().length, 0);
assert.equal(frames.size + timers.size, 0);

console.log('map_picker.mjs: ALL ASSERTIONS PASSED');
