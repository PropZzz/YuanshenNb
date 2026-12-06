import { cleanup, render, screen } from "@testing-library/react";
import { afterEach, expect, it } from "vitest";
import { AssistantMarkdown } from "./assistant-markdown";
afterEach(cleanup);
it("renders readable paragraphs, emphasis, code, lists and quotes without HTML", () => {
  const view = render(<AssistantMarkdown text={'上午 **高峰期**，安排 `09:00–10:30`。\n\n- 写提纲\n- 整理材料\n\n1. 查日程\n2. 再确认\n\n> 仅节律基线估算\n\n<img src=x onerror=alert(1)>'} />);
  expect(view.container.querySelector("strong")?.textContent).toBe("高峰期");
  expect(view.container.querySelector("code")?.textContent).toBe("09:00–10:30");
  expect(view.container.querySelectorAll("li")).toHaveLength(4);
  expect(view.container.querySelector("blockquote")?.textContent).toContain("仅节律基线估算");
  expect(view.container.querySelector("img")).toBeNull();
  expect(screen.getByText("<img src=x onerror=alert(1)>")).toBeDefined();
});
it("keeps incomplete delimiters as text and renders no active links", () => {
  const view = render(<AssistantMarkdown text={'**未闭合\n[javascript](javascript:alert(1))\n`未闭合'} />);
  expect(view.container.querySelector("a")).toBeNull();
  expect(view.container.textContent).toContain("**未闭合");
});
