import { cleanup, render, screen } from "@testing-library/react";
import { afterEach, expect, it } from "vitest";
import { buildGhostPreview } from "./assistant-preview";
import { AssistantGhostLayer } from "./assistant-ghost-layer";
import { useAssistantBridgeStore } from "@/stores/assistant-bridge-store";
import { projectDayInterval } from "./calendar-layout";
import type { ApiComponents } from "@/api/client";
import { TimeMap } from "./time-map";
import { weekDays } from "@/lib/datetime";

const startAt="2026-12-08T01:00:00Z", endAt="2026-12-08T02:00:00Z";
const item={ id:"i", title:"原日程", startAt,endAt } as ApiComponents["ScheduleItemDTO"];
const base={id:"p",status:"pending" as const,summary:"方案",conflicts:[]};
afterEach(()=>{cleanup();useAssistantBridgeStore.setState({ghostPreview:null});});
it("maps all five authoritative proposal kinds without changing their times",()=>{
 const create={title:"新增",startAt,endAt} as ApiComponents["CaptureDraft"];
 expect(buildGhostPreview({...base,kind:"create_schedule",createDraft:create})?.items[0].variant).toBe("create");
 const update=buildGhostPreview({...base,kind:"update_schedule",item,update:{startAt:"2026-12-08T03:00:00Z",endAt:"2026-12-08T04:00:00Z"}})!;
 expect(update.items.map(i=>i.variant)).toEqual(["move_from","move_to"]);
 expect(update.items[0].startAt).toBe(startAt);
 expect(buildGhostPreview({...base,kind:"cancel_schedule",item})?.items[0].variant).toBe("cancel");
 expect(buildGhostPreview({...base,kind:"confirm_meeting",meeting:{title:"会议",startAt,endAt,participantIds:[],cognitiveLoad:"low"}})?.items[0].title).toBe("会议");
 const rescue={strategy:"protect_recovery",feasible:true,diffItems:[{itemId:"i",title:"移动",beforeStartAt:startAt,beforeEndAt:endAt,afterStartAt:"2026-12-08T03:00:00Z",afterEndAt:"2026-12-08T04:00:00Z",reasonLabel:"恢复"}]} as ApiComponents["RescueOptionPlan"];
 expect(buildGhostPreview({...base,kind:"apply_rescue"},undefined,rescue)?.items.map(i=>i.variant)).toEqual(["move_from","move_to"]);
 expect(buildGhostPreview({...base,kind:"create_schedule",status:"applied",createDraft:create})).toBeNull();
});
it("projects cross-day intervals with the calendar clipping rule and omits invalid spans",()=>{
 expect(projectDayInterval({startAt:"2026-12-07T15:30:00Z",endAt:"2026-12-07T16:30:00Z"},"2026-12-08","Asia/Shanghai")).toEqual({startMinute:0,endMinute:30});
 expect(projectDayInterval({startAt,endAt:startAt},"2026-12-08","Asia/Shanghai")).toBeUndefined();
});
it("renders a read-only labeled ghost in its date column using existing interval positioning",()=>{
 useAssistantBridgeStore.setState({ghostPreview:{proposalId:"p",kind:"create_schedule",items:[{key:"new",title:"研究预览",startAt,endAt,variant:"create"}]}});
 const view=render(<AssistantGhostLayer day="2026-12-08" timezone="Asia/Shanghai" startHour={8} endHour={20} hourHeight={60}/>);
 const ghost=screen.getByLabelText(/拟新增.*研究预览/);
 expect(ghost.getAttribute("style")).toContain("pointer-events: none");
 expect(ghost.getAttribute("style")).toContain("top: 60px");
 expect(ghost.querySelector("button")).toBeNull();
 view.rerender(<AssistantGhostLayer day="2026-12-09" timezone="Asia/Shanghai" startHour={8} endHour={20} hourHeight={60}/>);
 expect(screen.queryByLabelText(/研究预览/)).toBeNull();
});
it.each(["day","week"])("integrates ghosts with the %s time map and expands its visible hours", mode => {
 useAssistantBridgeStore.setState({ghostPreview:{proposalId:"p",kind:"cancel_schedule",items:[{key:"old",title:"清晨安排",startAt:"2026-12-07T22:00:00Z",endAt:"2026-12-07T23:00:00Z",variant:"cancel"}]}});
 const {container}=render(<TimeMap days={mode==="day"?["2026-12-08"]:weekDays("2026-12-08")} items={[]} timezone="Asia/Shanghai" showEnergy={false} onEdit={()=>{}} onCreate={()=>{}}/>);
 const ghost=screen.getByLabelText(/拟取消.*清晨安排/);
 expect(ghost.closest(".map-day")?.getAttribute("data-day")).toBe("2026-12-08");
 expect(container.querySelector(".map-hours")?.textContent).toContain("06:00");
 expect(container.querySelectorAll(".assistant-calendar-ghost")).toHaveLength(1);
});
