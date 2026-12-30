// Writes the guided blink's three tones (VoiceCue.BlinkCycle) and its first alone (VoiceCue.BlinkOpen): node scripts/make-blink-cue.js
// 16-bit mono PCM at 22 050 Hz, like the voice cues. Open: a 988 Hz bell. Close: 330 Hz. Close firmly: 440 Hz. 2 s each.
const fs = require("fs"), path = require("path");
const RATE = 22050;
let frames, mix;
function clip(seconds) { frames = Math.round(RATE * seconds); mix = new Float64Array(frames); }

function held(from, seconds, hz, level) {
  for (let i = 0; i < seconds * RATE; i++) {
    const t = i / RATE, fade = Math.min(1, t / 0.08, (seconds - t) / 0.15);
    mix[Math.round(from * RATE) + i] += level * fade * (Math.sin(2 * Math.PI * hz * t) + 0.15 * Math.sin(4 * Math.PI * hz * t));
  }
}
function bell(from, hz, level) {
  for (let i = Math.round(from * RATE); i < frames; i++) {
    const t = i / RATE - from, fade = Math.min(1, t / 0.005, (frames - i) / (0.05 * RATE));
    mix[i] += level * fade * Math.exp(-4 * t) * (Math.sin(2 * Math.PI * hz * t) + 0.3 * Math.sin(4 * Math.PI * hz * t));
  }
}
function write(name) {
const wav = Buffer.alloc(44 + frames * 2);
wav.write("RIFF", 0); wav.writeUInt32LE(36 + frames * 2, 4); wav.write("WAVEfmt ", 8);
wav.writeUInt32LE(16, 16); wav.writeUInt16LE(1, 20); wav.writeUInt16LE(1, 22);
wav.writeUInt32LE(RATE, 24); wav.writeUInt32LE(RATE * 2, 28); wav.writeUInt16LE(2, 32); wav.writeUInt16LE(16, 34);
wav.write("data", 36); wav.writeUInt32LE(frames * 2, 40);
mix.forEach((v, i) => wav.writeInt16LE(Math.round(Math.max(-1, Math.min(1, v)) * 32767), 44 + i * 2));
const out = path.join(__dirname, "../shared/src/commonMain/composeResources/files", name);
fs.writeFileSync(out, wav);
console.log(out + ": " + wav.length + " bytes");
}

// (shorter than its 6 s, for the next one to start on time)
clip(5.6);
bell(0, 988, 0.3);
held(2, 1.9, 330, 0.16);
held(4, 1.5, 440, 0.16);
write("blink_cycle.wav");

clip(1.6);
bell(0, 988, 0.3);
write("blink_open.wav");
