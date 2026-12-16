// A tiny card-terminal soundboard, synthesized with Web Audio (no audio files).
// Off by default; the header toggle turns it on. Rate-limited so a stress test
// doesn't turn into noise.

let ctx: AudioContext | null = null
let lastPlayed = 0

function audio(): AudioContext | null {
  try {
    ctx ??= new AudioContext()
    if (ctx.state === 'suspended') void ctx.resume()
    return ctx
  } catch {
    return null
  }
}

function beep(a: AudioContext, at: number, freq: number, length: number, volume = 0.06, type: OscillatorType = 'square') {
  const osc = a.createOscillator()
  const gain = a.createGain()
  osc.type = type
  osc.frequency.value = freq
  gain.gain.setValueAtTime(volume, at)
  gain.gain.exponentialRampToValueAtTime(0.0001, at + length)
  osc.connect(gain).connect(a.destination)
  osc.start(at)
  osc.stop(at + length + 0.02)
}

/** The rattle of a thermal printer: short bursts of filtered noise. */
function printer(a: AudioContext, at: number) {
  const length = 0.22
  const buffer = a.createBuffer(1, Math.floor(a.sampleRate * length), a.sampleRate)
  const data = buffer.getChannelData(0)
  for (let i = 0; i < data.length; i++) {
    const t = i / a.sampleRate
    const ticking = Math.sin(t * 2 * Math.PI * 70) > 0.2 ? 1 : 0.25
    data[i] = (Math.random() * 2 - 1) * ticking
  }
  const source = a.createBufferSource()
  source.buffer = buffer
  const filter = a.createBiquadFilter()
  filter.type = 'bandpass'
  filter.frequency.value = 2600
  const gain = a.createGain()
  gain.gain.value = 0.05
  source.connect(filter).connect(gain).connect(a.destination)
  source.start(at)
}

export function playDecision(approved: boolean) {
  const now = performance.now()
  if (now - lastPlayed < 180) return
  lastPlayed = now
  const a = audio()
  if (!a) return
  const t = a.currentTime
  if (approved) {
    beep(a, t, 1568, 0.08)
    beep(a, t + 0.1, 2093, 0.1)
  } else {
    beep(a, t, 220, 0.25, 0.05, 'sawtooth')
  }
  printer(a, t + 0.12)
}

export function playAlarm() {
  const a = audio()
  if (!a) return
  const t = a.currentTime
  for (let i = 0; i < 3; i++) beep(a, t + i * 0.22, i % 2 ? 660 : 880, 0.16, 0.05)
}
