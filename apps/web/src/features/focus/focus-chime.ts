export async function playFocusCompleteChime(): Promise<void> {
  if (typeof globalThis.AudioContext !== "function") return;
  let context: AudioContext | undefined;
  const nodes: AudioNode[] = [];
  let closed = false;
  let cleanupTimeout: number | undefined;
  async function close() {
    if (closed) return;
    closed = true;
    window.clearTimeout(cleanupTimeout);
    for (const node of nodes) { try { node.disconnect(); } catch { /* Startup may have stopped before connecting. */ } }
    try { await context?.close(); } catch { /* Audio may already be unavailable. */ }
  }
  try {
    context = new AudioContext({ latencyHint: "playback" });
    // Autoplay policies can leave resume() pending instead of rejecting it.
    cleanupTimeout = window.setTimeout(() => { void close(); }, 900);
    await context.resume();
    if (closed) return;
    const start = context.currentTime;
    for (const [index, frequency] of [523.25, 659.25].entries()) {
      const tone = context.createOscillator(), envelope = context.createGain();
      nodes.push(tone, envelope);
      const at = start + index * .3;
      tone.type = "sine"; tone.frequency.value = frequency;
      envelope.gain.setValueAtTime(0, at);
      envelope.gain.linearRampToValueAtTime(.06, at + .025);
      envelope.gain.linearRampToValueAtTime(0, at + .24);
      tone.connect(envelope); envelope.connect(context.destination);
      if (index === 1) tone.onended = () => { void close(); };
      tone.start(at); tone.stop(at + .25);
    }
  } catch { await close(); }
}
