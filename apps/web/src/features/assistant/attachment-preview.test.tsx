import { cleanup, render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, expect, it, vi } from "vitest";
import { AttachmentPreviews } from "./attachment-preview";
afterEach(() => { cleanup(); vi.restoreAllMocks(); });
it("shows a 48px thumbnail and allows removing the selected attachment", async () => {
  const remove = vi.fn();
  render(<AttachmentPreviews attachments={[{ kind: "image", mimeType: "image/png", dataBase64: "cG5n" }]} onRemove={remove} />);
  expect(screen.getByRole("img").getAttribute("width")).toBe("48");
  expect(screen.getByRole("img").getAttribute("src")).toBe("data:image/png;base64,cG5n");
  await userEvent.click(screen.getByRole("button", { name: "移除附件 1" })); expect(remove).toHaveBeenCalledWith(0);
});
it("offers local audio playback and revokes the media URL on disposal", () => {
  const create = vi.fn(() => "blob:audio-preview"), revoke = vi.fn();
  Object.defineProperty(URL, "createObjectURL", { value: create, configurable: true });
  Object.defineProperty(URL, "revokeObjectURL", { value: revoke, configurable: true });
  const view = render(<AttachmentPreviews attachments={[{ kind: "audio", mimeType: "audio/wav", dataBase64: "d2F2", durationSeconds: 12 }]} />);
  expect(screen.getByText("12 秒")).toBeDefined();
  expect(screen.getByLabelText("试听语音 1").getAttribute("src")).toBe("blob:audio-preview");
  view.unmount(); expect(revoke).toHaveBeenCalledWith("blob:audio-preview");
  delete (URL as unknown as Record<string, unknown>).createObjectURL;
  delete (URL as unknown as Record<string, unknown>).revokeObjectURL;
});
