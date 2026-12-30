import { afterEach, expect, it } from "vitest";
import { cleanup, render, screen } from "@testing-library/react";
import type { ApiComponents } from "@/api/client";
import { RescueFlow } from "./rescue-flow";

afterEach(cleanup);
const plan = {feasible:true,diffItems:[{itemId:"item",title:"整理资料",beforeStartAt:"2026-12-21T01:00:00Z",beforeEndAt:"2026-12-21T02:00:00Z",afterStartAt:"2026-12-21T02:00:00Z",afterEndAt:"2026-12-21T03:00:00Z"}]} as ApiComponents["RescueOptionPlan"];
const energy = {timezone:"Asia/Shanghai",localDay:"2026-12-21",hourlyCurve:[{hourStartAt:"2026-12-21T01:00:00Z",score:31,tier:"depleted"},{hourStartAt:"2026-12-21T02:00:00Z",score:92,tier:"peak"}]} as ApiComponents["EnergyTodayResponse"];
it("projects the current server option and exact shared curve values without attributing a gain",()=>{
 const {rerender}=render(<RescueFlow plan={plan} timezone="Asia/Shanghai" energy={energy}/>);
 expect(screen.getByText(/同日整点预测/).textContent).toContain("09:00 31 分 → 10:00 92 分");
 rerender(<RescueFlow plan={plan} timezone="Asia/Shanghai" energy={{...energy,hourlyCurve:energy.hourlyCurve.slice(0,1)}}/>);
 expect(screen.queryByText(/同日整点预测/)).toBeNull();
});
it("does not extrapolate readings for a half-hour move or a different timezone",()=>{
 const partial={...plan,diffItems:[{...plan.diffItems[0],afterStartAt:"2026-12-21T02:30:00Z"}]};
 const {rerender}=render(<RescueFlow plan={partial} timezone="Asia/Shanghai" energy={energy}/>);
 expect(screen.queryByText(/同日整点预测/)).toBeNull();
 rerender(<RescueFlow plan={plan} timezone="UTC" energy={energy}/>);
 expect(screen.queryByText(/同日整点预测/)).toBeNull();
});
it("keeps long lists and insertions visible with original durations",()=>{
 const item = plan.diffItems[0];
 const {container}=render(<RescueFlow plan={{...plan,diffItems:[...Array(7).fill(item),{...item,op:"create",beforeStartAt:undefined,beforeEndAt:undefined}]}} timezone="UTC"/>);
 expect(container.querySelectorAll("tbody tr")).toHaveLength(8);
 expect(container.querySelector("tbody tr")?.textContent).toContain("新增任务");
 expect(screen.getByText(/调整 7 项原日程/)).toBeTruthy();
});
