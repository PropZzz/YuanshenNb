import { expect } from "@playwright/test";

/** Inspect compiled styles and the same navigation DOM used by visitors. */
export async function assertVisualRefinement(page, route, theme, { locked = false, guest = false } = {}) {
  const pathname = route.split("?")[0];
  await expect(page).toHaveURL(url => url.pathname === pathname);
  await expect(page.locator(".mobile-quick-add")).toHaveCount(pathname === "/calendar" ? 0 : 1);
  await expect(page.locator(".topbar-add")).toHaveCount(pathname === "/calendar" ? 0 : 1);
  const state = await page.evaluate(() => {
    const canvas = document.createElement("canvas"); canvas.width = canvas.height = 1;
    const context = canvas.getContext("2d");
    const rgb = color => { context.clearRect(0, 0, 1, 1); context.fillStyle = color; context.fillRect(0, 0, 1, 1); return [...context.getImageData(0, 0, 1, 1).data].slice(0, 3); };
    const luminance = color => rgb(color).map(value => value / 255).map(value => value <= .04045 ? value / 12.92 : ((value + .055) / 1.055) ** 2.4).reduce((sum, value, index) => sum + value * [.2126, .7152, .0722][index], 0);
    const contrast = (a, b) => { const l1 = luminance(a), l2 = luminance(b); return (Math.max(l1, l2) + .05) / (Math.min(l1, l2) + .05); };
    const pill = document.querySelector(".connection-pill"), dot = pill.querySelector(".status-dot");
    const pillStyle = getComputedStyle(pill), dotColor = getComputedStyle(dot).backgroundColor;
    const surface = getComputedStyle(document.documentElement).getPropertyValue("--rc-surface-container-lowest").trim();
    const swatches = selector => [...document.querySelectorAll(selector)].map(node => {
      const style = getComputedStyle(node); return { color: style.backgroundColor, rgb: rgb(style.backgroundColor), contrast: contrast(style.backgroundColor, surface) };
    });
    const nav = document.querySelector(".mobile-navigation");
    return {
      width: innerWidth, overflow: document.documentElement.scrollWidth > innerWidth,
      pill: { text: pill.textContent.trim(), classes: [...pill.classList], dot: rgb(dotColor), textContrast: contrast(pillStyle.color, pillStyle.backgroundColor), lineHeight: Number.parseFloat(pillStyle.lineHeight), height: pill.getBoundingClientRect().height },
      mobilePaths: [...nav.querySelectorAll("a")].map(link => link.getAttribute("href")),
      mobileActive: nav.querySelector('[aria-current="page"]')?.getAttribute("href") ?? null,
      mobileLabels: [...nav.querySelectorAll("small")].map(label => ({ text: label.textContent, whiteSpace: getComputedStyle(label).whiteSpace, width: label.getBoundingClientRect().width, parentWidth: label.parentElement.getBoundingClientRect().width })),
      quickAddCount: document.querySelectorAll(".mobile-quick-add").length,
      topbarAddCount: document.querySelectorAll(".topbar-add").length,
      calendarLegend: swatches(".map-legend > span > i.event-deep_work,.map-legend > span > i.event-meeting,.map-legend > span > i.event-recovery"),
      teamLegend: swatches(".team-map-legend i"),
    };
  });
  expect(state.overflow).toBe(false);
  expect(state.mobilePaths).toEqual(["/focus", "/calendar", "/energy", "/team", "/profile"]);
  expect(state.pill.classes).toContain(locked || guest ? "is-neutral" : "is-reconnecting");
  expect(state.pill.textContrast).toBeGreaterThanOrEqual(4.5);
  if (!locked && !guest) expect(state.pill.dot).toEqual(theme === "dark" ? [251, 191, 36] : [217, 119, 6]);
  expect(state.quickAddCount).toBe(pathname === "/calendar" ? 0 : 1);
  expect(state.topbarAddCount).toBe(pathname === "/calendar" ? 0 : 1);
  if (state.width <= 780) {
    for (const label of state.mobileLabels) { expect(label.whiteSpace).toBe("nowrap"); expect(label.width).toBeLessThanOrEqual(label.parentWidth); }
    expect(state.mobileLabels.map(label => label.text)).toEqual(["专注", "智能日历", "精力", "团队", "我的"]);
    if (!locked) expect(state.mobileActive).toBe(["/focus", "/calendar", "/energy", "/team"].includes(pathname) ? pathname : pathname === "/integrations" ? "/calendar" : "/profile");
  }
  if (theme === "dark") for (const legend of [state.calendarLegend, state.teamLegend]) {
    if (!legend.length) continue;
    expect(legend).toHaveLength(3);
    for (const swatch of legend) expect(swatch.contrast).toBeGreaterThanOrEqual(3);
    for (let i = 0; i < legend.length; i++) for (let j = i + 1; j < legend.length; j++) {
      const distance = Math.hypot(...legend[i].rgb.map((value, index) => value - legend[j].rgb[index]));
      expect(distance).toBeGreaterThanOrEqual(50);
    }
  }
  return state;
}
