import { afterEach, expect, it } from "vitest";
import { cleanup, render, screen } from "@testing-library/react";
import { FocusTimer } from "./focus-timer";
afterEach(cleanup);
it("keeps the accumulated timer when the visible sixty-minute window advances",()=>{
 const {rerender}=render(<FocusTimer startedAt={null} savedSeconds={3599} total={7200} mode="flow"/>);
 expect(screen.getByRole("timer").textContent).toBe("59:59");
 expect(screen.getByText("60 分钟")).toBeTruthy();
 rerender(<FocusTimer startedAt={null} savedSeconds={3600} total={7200} mode="flow"/>);
 expect(screen.getByRole("timer").textContent).toBe("60:00");
 expect(screen.getByText("120 分钟")).toBeTruthy();
});
it("keeps countdown remaining time separate from the planned duration scale",()=>{
 render(<FocusTimer startedAt={null} savedSeconds={1455} total={7200} mode="countdown"/>);
 expect(screen.getByRole("timer").textContent).toBe("95:45");
 expect(screen.getByText(/剩余时间/)).toBeTruthy();
 expect(screen.getByText("120 分钟")).toBeTruthy();
});
