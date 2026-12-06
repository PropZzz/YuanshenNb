const MAX_MEDIA_BYTES = 3 * 1024 * 1024;
export const MAX_AUDIO_SECONDS = 60;

export function imageDimensions(width: number, height: number) {
  if (!Number.isFinite(width) || !Number.isFinite(height) || width <= 0 || height <= 0) throw new Error("图片尺寸无效");
  const scale = Math.min(1, 1280 / Math.max(width, height));
  return { width: Math.max(1, Math.round(width * scale)), height: Math.max(1, Math.round(height * scale)) };
}

export function blobBase64(blob: Blob): Promise<string> {
  if (blob.size > MAX_MEDIA_BYTES) return Promise.reject(new Error("压缩后的附件超过 3 MiB，请缩小后重试"));
  return new Promise((resolve, reject) => {
    const reader = new FileReader();
    reader.onload = () => resolve(String(reader.result).split(",")[1]);
    reader.onerror = () => reject(new Error("读取附件失败，请重试"));
    reader.readAsDataURL(blob);
  });
}

export async function imageAttachment(file: File) {
  if (!["image/jpeg", "image/png", "image/webp"].includes(file.type)) throw new Error("请选择 JPEG、PNG 或 WebP 图片");
  if (file.size > 20 * 1024 * 1024) throw new Error("原图超过 20 MiB，请先缩小图片");
  const bitmap = await createImageBitmap(file, { imageOrientation: "from-image" });
  try {
    const { width, height } = imageDimensions(bitmap.width, bitmap.height);
    const canvas = document.createElement("canvas"); canvas.width = width; canvas.height = height;
    const context = canvas.getContext("2d");
    if (!context) throw new Error("浏览器无法处理图片，请使用文字录入");
    context.fillStyle = "#ffffff"; context.fillRect(0, 0, width, height);
    context.drawImage(bitmap, 0, 0, width, height);
    const jpeg = await new Promise<Blob>((resolve, reject) => canvas.toBlob(blob => blob ? resolve(blob) : reject(new Error("图片压缩失败")), "image/jpeg", 0.8));
    return { kind: "image" as const, mimeType: "image/jpeg" as const, dataBase64: await blobBase64(jpeg) };
  } finally { bitmap.close(); }
}

export function encodeMonoWav(samples: Float32Array): ArrayBuffer {
  const buffer = new ArrayBuffer(44 + samples.length * 2), view = new DataView(buffer);
  const ascii = (offset: number, value: string) => { for (let i = 0; i < value.length; i++) view.setUint8(offset + i, value.charCodeAt(i)); };
  ascii(0, "RIFF"); view.setUint32(4, buffer.byteLength - 8, true); ascii(8, "WAVE"); ascii(12, "fmt ");
  view.setUint32(16, 16, true); view.setUint16(20, 1, true); view.setUint16(22, 1, true);
  view.setUint32(24, 16000, true); view.setUint32(28, 32000, true); view.setUint16(32, 2, true); view.setUint16(34, 16, true);
  ascii(36, "data"); view.setUint32(40, samples.length * 2, true);
  samples.forEach((value, i) => { const sample = Math.max(-1, Math.min(1, value)); view.setInt16(44 + i * 2, sample * (sample < 0 ? 32768 : 32767), true); });
  return buffer;
}

async function normalizeAudio(blob: Blob): Promise<Blob> {
  if (typeof AudioContext === "undefined" || typeof OfflineAudioContext === "undefined") throw new Error("浏览器无法转换录音，请使用文字录入");
  const decoder = new AudioContext();
  try {
    const source = await decoder.decodeAudioData(await blob.arrayBuffer());
    const duration = Math.min(source.duration, MAX_AUDIO_SECONDS);
    if (duration <= 0) throw new Error("未录到声音，请重试");
    const renderer = new OfflineAudioContext(1, Math.ceil(duration * 16000), 16000);
    const node = renderer.createBufferSource(); node.buffer = source; node.connect(renderer.destination); node.start();
    const rendered = await renderer.startRendering();
    return new Blob([encodeMonoWav(rendered.getChannelData(0))], { type: "audio/wav" });
  } finally { await decoder.close(); }
}

export type RecordingSession = { result: Promise<Blob>; stop: () => void; cancel: () => void };
export async function startRecording(): Promise<RecordingSession> {
  if (typeof MediaRecorder === "undefined" || !navigator.mediaDevices?.getUserMedia) throw new Error("当前浏览器不支持录音，请使用文字或图片录入");
  let stream: MediaStream;
  try { stream = await navigator.mediaDevices.getUserMedia({ audio: { sampleRate: 16000, channelCount: 1 }, video: false }); }
  catch (error) {
    if (error instanceof DOMException && ["NotAllowedError", "SecurityError"].includes(error.name)) throw new Error("麦克风权限被拒绝，请在浏览器设置中允许后重试");
    throw new Error("无法打开麦克风，请检查设备是否被占用");
  }
  const release = () => stream.getTracks().forEach(track => track.stop());
  try {
    const mimeType = ["audio/webm;codecs=opus", "audio/mp4"].find(type => MediaRecorder.isTypeSupported(type));
    if (!mimeType) throw new Error("当前浏览器不支持所需录音格式，请使用文字录入");
    const recorder = new MediaRecorder(stream, { mimeType, audioBitsPerSecond: 32000 });
    let cancelled = false, timer: ReturnType<typeof setTimeout>, size = 0;
    const chunks: Blob[] = [];
    const stop = () => { if (recorder.state !== "inactive") recorder.stop(); };
    const result = new Promise<Blob>((resolve, reject) => {
      recorder.ondataavailable = event => {
        if (event.data.size) { chunks.push(event.data); size += event.data.size; }
        if (size > MAX_MEDIA_BYTES) { cancelled = true; stop(); }
      };
      recorder.onerror = () => { clearTimeout(timer); release(); reject(new Error("录音失败，请重试")); };
      recorder.onstop = () => {
        clearTimeout(timer); release();
        if (cancelled) { reject(new Error("录音已取消")); return; }
        normalizeAudio(new Blob(chunks, { type: mimeType })).then(resolve, reject);
      };
    });
    recorder.start(250); timer = setTimeout(stop, MAX_AUDIO_SECONDS * 1000);
    return { result, stop, cancel: () => { cancelled = true; stop(); release(); } };
  } catch (error) { release(); throw error; }
}
