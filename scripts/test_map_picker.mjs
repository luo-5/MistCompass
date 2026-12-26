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

class FakeImage {
  constructor() { this._src = ''; this.naturalWidth = 256; }
  set src(val) { this._src = val; imgSrcs.push(val); }
  get src() { return this._src; }
}

const sandbox = {
  console,
  Math,
  Number,
  Map,
  Array,
  String,
  Boolean,
  RegExp,
  setTimeout: () => 0,
  requestAnimationFrame: (cb) => cb(),
  devicePixelRatio: 2,
  innerWidth: 412,
  innerHeight: 915,
  Image: FakeImage,
  document: {
    documentElement: {},
    querySelector: () => makeEl(),
    querySelectorAll: () => [],
    getElementById: (id) => elements[id] || makeEl(id)
  },
  window: {
    matchMedia: query => query === '(prefers-color-scheme: dark)' ? darkScheme : null,
    innerWidth: 412,
    innerHeight: 915,
    devicePixelRatio: 2,
    addEventListener() {},
    AndroidBridge: {
      onCenterChanged(lat, lng, crs) { notified.push({ lat, lng, crs }); },
      onRouteChanged(encoded) { routes.push(encoded); },
      onZoomChanged() {}
    }
  }
};
sandbox.globalThis = sandbox;
sandbox.window.window = sandbox.window;
vm.createContext(sandbox);
vm.runInContext(scriptMatch[1], sandbox);

// Theme and language must not trigger coordinate callbacks or change the tile source.
assert.match(html, /@media \(prefers-color-scheme: dark\)[\s\S]*\.attribution-badge/);
assert.match(html, /@media \(prefers-reduced-motion: reduce\)/);
assert.ok(fills.includes('#f0fdfa'));
const initialRequests = imgSrcs.length;
darkScheme.matches = true;
darkScheme.toggle();
assert.equal(fills.at(-1), '#12282f');
darkScheme.matches = false;
darkScheme.toggle();
assert.equal(fills.at(-1), '#f0fdfa');
sandbox.window.useEnglish();
assert.equal(sandbox.document.documentElement.lang, 'en');
assert.match(elements.mapCanvas['aria-label'], /arrow keys/);
assert.equal(elements.attributionBadge.textContent, '© OpenStreetMap contributors (ODbL)');
assert.equal(imgSrcs.length, initialRequests);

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
const wgsNow = notified.at(-1);
assert.equal(wgsNow.crs, 'WGS84');
assert.ok(Math.abs(wgsNow.lat - gcjNow.lat) > 1e-4, 'Changing custom CRS GCJ02 -> WGS84 must reconvert center');
assert.ok(imgSrcs.some((u) => u.includes('alt.example.com')), 'Custom cache must be cleared so new template loads');

// 5. Numeric {s} template for AMap-style hosts
imgSrcs.length = 0;
sandbox.window.setCustomTileTemplate('https://webrd0{s}.is.autonavi.example.com/{z}/{x}/{y}.png', 'GCJ02');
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
assert.deepEqual(markers.slice(-2), ['1', '2']);
assert.equal(strokes.at(-1), '#0f766e');
darkScheme.matches = true;
darkScheme.toggle();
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

console.log('map_picker.mjs: ALL ASSERTIONS PASSED');
