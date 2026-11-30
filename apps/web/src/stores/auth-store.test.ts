import { afterEach, describe, expect, it } from "vitest";
import { applyThemeToDom } from "./auth-store";

describe("applyThemeToDom", () => {
  afterEach(() => {
    document.documentElement.classList.remove("dark");
    document.documentElement.style.colorScheme = "";
    document.head.querySelectorAll('meta[name="theme-color"]').forEach((node) => node.remove());
  });

  it("syncs html class, colorScheme, and theme-color meta between light and dark", () => {
    const meta = document.createElement("meta");
    meta.setAttribute("name", "theme-color");
    meta.setAttribute("content", "#f6f8f9");
    document.head.appendChild(meta);

    applyThemeToDom("dark");
    expect(document.documentElement.classList.contains("dark")).toBe(true);
    expect(document.documentElement.style.colorScheme).toBe("dark");
    expect(meta.getAttribute("content")).toBe("#0a1113");

    applyThemeToDom("light");
    expect(document.documentElement.classList.contains("dark")).toBe(false);
    expect(document.documentElement.style.colorScheme).toBe("light");
    expect(meta.getAttribute("content")).toBe("#f6f8f9");
  });
});
