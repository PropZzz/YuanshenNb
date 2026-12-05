import { act, cleanup, render, screen } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { FocusTimer } from "./focus-timer";

function audioPlayback() {
  const oscillators: ReturnType<typeof oscillator>[] = [];
  const gains: ReturnType<typeof gain>[] = [];
  function oscillator() {
    return { type: "triangle", frequency: { value: 0 }, connect: vi.fn(), disconnect: vi.fn(), start: vi.fn(), stop: vi.fn(), onended: null as (() => void) | null };
  }
  function gain() {
    return { gain: { setValueAtTime: vi.fn(), linearRampToValueAtTime: vi.fn() }, connect: vi.fn(), disconnect: vi.fn() };
  }
  return {
    currentTime: 10, destination: {}, oscillators, gains,
    resume: vi.fn().mockResolvedValue(undefined), close: vi.fn().mockResolvedValue(undefined),
    createOscillator: () => { const node = oscillator(); oscillators.push(node); return node; },
    createGain: () => { const node = gain(); gains.push(node); return node; },
  };
}
let playbacks: ReturnType<typeof audioPlayback>[];
let audio: ReturnType<typeof vi.fn>;
const initialTitle = "今日工作台 · 时序智配";
beforeEach(() => {
  vi.useFakeTimers(); vi.setSystemTime(new Date("2026-12-01T10:00:00Z"));
  document.title = initialTitle; playbacks = [];
  audio = vi.fn(function () { const playback = audioPlayback(); playbacks.push(playback); return playback; });
  vi.stubGlobal("AudioContext", audio);
});
afterEach(() => { cleanup(); document.title = initialTitle; vi.unstubAllGlobals(); vi.useRealTimers(); });
const tick = async (milliseconds: number) => { await act(async () => { vi.advanceTimersByTime(milliseconds); }); };

describe("focus timer background feedback", () => {
  it("calls completion once for a segment and reports an expired restored segment", async () => {
    const complete = vi.fn(), startedAt = Date.now();
    const view = render(<FocusTimer startedAt={startedAt} savedSeconds={0} total={2} mode="countdown" completionId="first-run" onComplete={complete} />);
    await tick(2_000); await tick(3_000);
    expect(complete).toHaveBeenCalledTimes(1);
    view.rerender(<FocusTimer startedAt={startedAt} savedSeconds={0} total={2} mode="countdown" completionId="first-run" onComplete={complete} />);
    expect(complete).toHaveBeenCalledTimes(1);
    view.unmount();
    render(<FocusTimer startedAt={startedAt} savedSeconds={0} total={2} mode="countdown" completionId="restored-run" onComplete={complete} />);
    expect(complete).toHaveBeenCalledTimes(2);
  });

  it("updates the title with isolated second ticks and restores it on pause", async () => {
    const startedAt = Date.now(); let pageRenders = 0;
    function Page({ running }: { running: boolean }) { pageRenders++; return <FocusTimer startedAt={running ? startedAt : null} savedSeconds={0} total={60} mode="flow" />; }
    const view = render(<Page running />);
    expect(document.title).toBe("00:00 · 专注中 · 时序智配");
    await tick(3_000);
    expect(document.title).toBe("00:03 · 专注中 · 时序智配");
    expect(screen.getByRole("timer").textContent).toBe("00:03");
    expect(pageRenders).toBe(1);
    view.rerender(<Page running={false} />);
    expect(document.title).toBe(initialTitle);
    await tick(2_000); expect(document.title).toBe(initialTitle);
  });

  it("shows the remaining countdown in the title and marks its first zero", async () => {
    render(<FocusTimer startedAt={Date.now()} savedSeconds={0} total={2} mode="countdown" />);
    expect(document.title).toBe("00:02 · 专注中 · 时序智配");
    await tick(1_000); expect(document.title).toBe("00:01 · 专注中 · 时序智配");
    await tick(1_000); expect(document.title).toBe("专注时间已到 · 时序智配");
    expect(audio).toHaveBeenCalledTimes(1);
  });

  it("restores the pre-mount title on unmount and uses the default for an empty title", () => {
    const view = render(<FocusTimer startedAt={Date.now()} savedSeconds={0} total={60} mode="flow" />);
    view.unmount(); expect(document.title).toBe(initialTitle);
    document.title = "";
    const empty = render(<FocusTimer startedAt={Date.now()} savedSeconds={0} total={60} mode="flow" />);
    empty.unmount(); expect(document.title).toBe("时序智配 · Temporal Intelligence Scheduler");
  });

  it("preserves the original title when an account replaces the timer in one render", () => {
    const view = render(<FocusTimer key="first-account" startedAt={Date.now()} savedSeconds={0} total={60} mode="flow" />);
    expect(document.title).toBe("00:00 · 专注中 · 时序智配");
    view.rerender(<FocusTimer key="second-account" startedAt={null} savedSeconds={0} total={60} mode="flow" />);
    expect(document.title).toBe(initialTitle);
  });

  it("rings only once for a startedAt session through rerenders and clock corrections", async () => {
    const startedAt = Date.now();
    const view = render(<FocusTimer startedAt={startedAt} savedSeconds={0} total={1} mode="countdown" />);
    await tick(1_000); expect(audio).toHaveBeenCalledTimes(1);
    view.rerender(<FocusTimer startedAt={startedAt} savedSeconds={0} total={3} mode="countdown" />);
    await tick(5_000); expect(audio).toHaveBeenCalledTimes(1);
    view.rerender(<FocusTimer startedAt={Date.now()} savedSeconds={0} total={1} mode="countdown" />);
    await tick(1_000); expect(audio).toHaveBeenCalledTimes(2);
  });

  it("does not ring for an already expired initial snapshot or a different expired session", async () => {
    const view = render(<FocusTimer startedAt={Date.now() - 10_000} savedSeconds={0} total={1} mode="countdown" />);
    await tick(2_000); expect(audio).not.toHaveBeenCalled();
    view.rerender(<FocusTimer startedAt={Date.now()} savedSeconds={0} total={10} mode="countdown" />);
    view.rerender(<FocusTimer startedAt={Date.now() - 20_000} savedSeconds={0} total={10} mode="countdown" />);
    await tick(2_000); expect(audio).not.toHaveBeenCalled();
  });

  it("never rings in flow mode, including when it passes the planned duration", async () => {
    render(<FocusTimer startedAt={Date.now()} savedSeconds={0} total={1} mode="flow" />);
    await tick(3_000); expect(audio).not.toHaveBeenCalled();
    expect(document.title).toBe("00:03 · 专注中 · 时序智配");
  });

  it("plays two soft faded sine notes under one second and releases the audio context", async () => {
    render(<FocusTimer startedAt={Date.now()} savedSeconds={0} total={1} mode="countdown" />);
    await tick(1_000);
    expect(playbacks).toHaveLength(1);
    const playback = playbacks[0];
    expect(playback.oscillators).toHaveLength(2); expect(playback.gains).toHaveLength(2);
    for (const [index, node] of playback.oscillators.entries()) {
      expect(node.type).toBe("sine");
      const start = node.start.mock.calls[0][0] as number, stop = node.stop.mock.calls[0][0] as number;
      expect(start).toBeGreaterThanOrEqual(playback.currentTime);
      expect(stop).toBeGreaterThan(start); expect(stop - playback.currentTime).toBeLessThan(1);
      const envelope = playback.gains[index].gain;
      expect(envelope.setValueAtTime.mock.calls[0][0]).toBe(0);
      expect(envelope.linearRampToValueAtTime.mock.calls[0][0]).toBeGreaterThan(0);
      expect(envelope.linearRampToValueAtTime.mock.calls[0][0]).toBeLessThanOrEqual(.1);
      expect(envelope.linearRampToValueAtTime.mock.calls.at(-1)?.[0]).toBe(0);
    }
    await act(async () => { playback.oscillators.at(-1)?.onended?.(); });
    expect(playback.close).toHaveBeenCalledTimes(1);
    expect(playback.oscillators.every(node => node.disconnect.mock.calls.length === 1)).toBe(true);
    expect(playback.gains.every(node => node.disconnect.mock.calls.length === 1)).toBe(true);
  });

  it("silently skips unsupported audio and denied context construction", async () => {
    vi.stubGlobal("AudioContext", undefined);
    const view = render(<FocusTimer startedAt={Date.now()} savedSeconds={0} total={1} mode="countdown" />);
    await tick(1_000); expect(screen.getByRole("timer").textContent).toBe("00:00");
    vi.stubGlobal("AudioContext", vi.fn(function () { throw new Error("Audio denied"); }));
    view.rerender(<FocusTimer startedAt={Date.now()} savedSeconds={0} total={1} mode="countdown" />);
    await tick(1_000); expect(screen.getByRole("timer").textContent).toBe("00:00");
  });

  it("silently closes a context when autoplay and context closing are denied", async () => {
    const playback = audioPlayback();
    playback.resume.mockRejectedValue(new Error("Autoplay denied")); playback.close.mockRejectedValue(new Error("Already closed"));
    vi.stubGlobal("AudioContext", vi.fn(function () { return playback; }));
    render(<FocusTimer startedAt={Date.now()} savedSeconds={0} total={1} mode="countdown" />);
    await tick(1_000);
    expect(playback.close).toHaveBeenCalledTimes(1);
    expect(playback.oscillators).toHaveLength(0);
  });

  it("releases a context when autoplay never settles and ignores a late resume", async () => {
    const playback = audioPlayback(); let resume!: () => void;
    playback.resume.mockImplementation(() => new Promise<void>(done => { resume = done; }));
    vi.stubGlobal("AudioContext", vi.fn(function () { return playback; }));
    render(<FocusTimer startedAt={Date.now()} savedSeconds={0} total={1} mode="countdown" />);
    await tick(1_000); expect(playback.close).not.toHaveBeenCalled();
    await tick(1_000); expect(playback.close).toHaveBeenCalledTimes(1);
    await act(async () => resume());
    expect(playback.oscillators).toHaveLength(0); expect(playback.close).toHaveBeenCalledTimes(1);
  });
});
