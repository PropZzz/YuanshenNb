import { afterEach, describe, expect, it, vi } from "vitest";
import { blobBase64, encodeMonoWav, imageAttachment, imageDimensions, startRecording } from "./media-utils";

afterEach(() => { vi.useRealTimers(); vi.restoreAllMocks(); vi.unstubAllGlobals(); });

describe("image preparation", () => {
  it("preserves aspect ratio and never enlarges a small image", () => {
    expect(imageDimensions(2400, 1800)).toEqual({ width: 1280, height: 960 });
    expect(imageDimensions(640, 480)).toEqual({ width: 640, height: 480 });
    expect(imageDimensions(800, 2000)).toEqual({ width: 512, height: 1280 });
  });
  it("rejects invalid dimensions and non-image input", async () => {
    expect(() => imageDimensions(0, 200)).toThrow();
    await expect(imageAttachment(new File(["x"], "secret.pdf", { type: "application/pdf" }))).rejects.toThrow("JPEG");
  });
  it("compresses pasted PNG to JPEG 0.8, paints transparency white and releases the bitmap", async () => {
    const close = vi.fn(), drawImage = vi.fn(), fillRect = vi.fn();
    vi.stubGlobal("createImageBitmap", vi.fn().mockResolvedValue({ width: 2560, height: 1280, close }));
    vi.spyOn(HTMLCanvasElement.prototype, "getContext").mockReturnValue({ drawImage, fillRect } as unknown as CanvasRenderingContext2D);
    const toBlob = vi.spyOn(HTMLCanvasElement.prototype, "toBlob").mockImplementation(function (callback) { callback(new Blob(["jpeg"], { type: "image/jpeg" })); });
    const attachment = await imageAttachment(new File(["png"], "clipboard.png", { type: "image/png" }));
    expect(attachment).toEqual({ kind: "image", mimeType: "image/jpeg", dataBase64: "anBlZw==" });
    expect(toBlob).toHaveBeenCalledWith(expect.any(Function), "image/jpeg", 0.8);
    expect(drawImage).toHaveBeenCalledWith(expect.anything(), 0, 0, 1280, 640);
    expect(fillRect).toHaveBeenCalled(); expect(close).toHaveBeenCalledOnce();
  });
  it("base64-encodes in memory", async () => {
    await expect(blobBase64(new Blob(["hello"]))).resolves.toBe("aGVsbG8=");
  });
});

describe("audio capture", () => {
  it("writes mono 16kHz signed PCM with saturated sample values", () => {
    const wav = encodeMonoWav(new Float32Array([-2, 0, 2]));
    const view = new DataView(wav);
    expect(view.getUint16(22, true)).toBe(1); expect(view.getUint32(24, true)).toBe(16000);
    expect(view.getInt16(44, true)).toBe(-32768); expect(view.getInt16(48, true)).toBe(32767);
    expect(view.getUint32(40, true)).toBe(6);
  });
  it("reports an unavailable microphone without starting capture", async () => {
    vi.stubGlobal("MediaRecorder", undefined);
    await expect(startRecording()).rejects.toThrow("录音");
  });
  it("explains microphone permission denial", async () => {
    vi.stubGlobal("MediaRecorder", class { static isTypeSupported() { return true; } });
    Object.defineProperty(navigator, "mediaDevices", { configurable: true, value: { getUserMedia: vi.fn().mockRejectedValue(new DOMException("denied", "NotAllowedError")) } });
    await expect(startRecording()).rejects.toThrow("麦克风权限");
  });
  it("releases microphone tracks when a recorder format is unavailable", async () => {
    const stop = vi.fn();
    Object.defineProperty(navigator, "mediaDevices", { configurable: true, value: { getUserMedia: vi.fn().mockResolvedValue({ getTracks: () => [{ stop }] }) } });
    vi.stubGlobal("MediaRecorder", class { static isTypeSupported() { return false; } });
    await expect(startRecording()).rejects.toThrow("录音格式");
    expect(stop).toHaveBeenCalledOnce();
  });
  it("cancels the recorder, releases tracks and clears the duration timer", async () => {
    vi.useFakeTimers(); const stopTrack = vi.fn();
    Object.defineProperty(navigator, "mediaDevices", { configurable: true, value: { getUserMedia: vi.fn().mockResolvedValue({ getTracks: () => [{ stop: stopTrack }] }) } });
    class Recorder {
      static isTypeSupported() { return true; }
      state = "inactive"; onstop?: () => void;
      start() { this.state = "recording"; }
      stop() { this.state = "inactive"; this.onstop?.(); }
    }
    vi.stubGlobal("MediaRecorder", Recorder);
    const session = await startRecording(), result = expect(session.result).rejects.toThrow("录音已取消");
    session.cancel(); await result;
    expect(stopTrack).toHaveBeenCalled(); expect(vi.getTimerCount()).toBe(0);
  });
  it("automatically stops at sixty seconds and releases the microphone even if conversion is unavailable", async () => {
    vi.useFakeTimers(); const stopTrack = vi.fn(), stopRecorder = vi.fn();
    Object.defineProperty(navigator, "mediaDevices", { configurable: true, value: { getUserMedia: vi.fn().mockResolvedValue({ getTracks: () => [{ stop: stopTrack }] }) } });
    class Recorder {
      static isTypeSupported() { return true; }
      state = "inactive"; onstop?: () => void;
      start() { this.state = "recording"; }
      stop() { stopRecorder(); this.state = "inactive"; this.onstop?.(); }
    }
    vi.stubGlobal("MediaRecorder", Recorder); vi.stubGlobal("AudioContext", undefined);
    const session = await startRecording(), result = expect(session.result).rejects.toThrow("转换录音");
    vi.advanceTimersByTime(59999); expect(stopRecorder).not.toHaveBeenCalled();
    vi.advanceTimersByTime(1); await result;
    expect(stopRecorder).toHaveBeenCalledOnce(); expect(stopTrack).toHaveBeenCalledOnce();
  });
});
