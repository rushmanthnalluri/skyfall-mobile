// Exercise Studio's actual inline script with a simulated WebRTC peer and hub.
// Run with node --test tests/studio_viewer.test.js.
const { test } = require("node:test");
const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");
const vm = require("node:vm");

const html = fs.readFileSync(path.join(__dirname, "../companion/skyfall_studio/ui.html"), "utf8");
const script = html.match(/<script>([\s\S]*?)<\/script>/)[1];

function studio() {
  const elements = {};
  const calls = [];
  const peers = [];
  const signals = [
    {type: "webrtc/ice", payload: {candidate: "remote"}},
    {type: "webrtc/offer", payload: {sdp: "test offer"}},
  ];
  class Peer {
    constructor() { peers.push(this); this.ice = []; }
    async setRemoteDescription(offer) { this.remoteDescription = offer; }
    async createAnswer() { return {type: "answer", sdp: "test answer"}; }
    async setLocalDescription(answer) {
      this.localDescription = answer;
      this.onicecandidate({candidate: {toJSON: () => ({candidate: "local"})}});
    }
    async addIceCandidate(candidate) {
      assert.ok(this.remoteDescription);
      this.ice.push(candidate.candidate);
    }
    close() { this.closed = true; }
  }
  const sandbox = vm.createContext({
    window: {addEventListener() {}, RTCPeerConnection: Peer},
    document: {getElementById(id) {
      return elements[id] ??= {
        value: "device", addEventListener() {}, showModal() {this.open = true;},
        close() {this.open = false;},
      };
    }},
    crypto: {randomUUID: () => "session"},
    RTCPeerConnection: Peer, URLSearchParams,
    setTimeout(fn) { sandbox.poll = fn; }, clearTimeout() {}, setInterval() {},
    async fetch(url, options) {
      if (url === "/api/devices") return new Promise(() => {});
      if (url === "/api/rpc") calls.push(JSON.parse(options.body));
      return {json: async () => url.startsWith("/api/signals") ? {signals} : {status: "success"}};
    },
  });
  vm.runInContext(script, sandbox);
  return {ui: sandbox, elements, peers, signals, calls};
}

test("viewer answers once, queues early ICE and closes on device stop", async () => {
  const {ui, peers, elements, signals, calls} = studio();
  await ui.startLive();
  await ui.poll();
  assert.deepEqual(calls.map(c => c.method), ["stream/start", "webrtc/answer", "webrtc/ice"]);
  assert.deepEqual(peers[0].ice, ["remote"]);
  assert.equal(elements.viewer.open, true);
  signals.push({type: "stream/stopped", payload: {reason: "stopped_on_device"}});
  await ui.poll();
  assert.equal(peers[0].closed, true);
  assert.equal(elements.viewer.open, false);
  assert.equal(calls.length, 3);
});

test("cancelling while waiting stops only the requested viewer", async () => {
  const {ui, peers, elements, calls} = studio();
  const pending = ui.startLive();
  elements.deviceSelect.value = "other device";
  ui.stopLive();
  await pending;
  assert.equal(peers[0].closed, true);
  assert.deepEqual(calls.map(c => c.method), ["stream/start", "stream/stop"]);
  assert.equal(calls[1].deviceId, "device");
  assert.equal(calls[1].params.sessionId, "session");
});
