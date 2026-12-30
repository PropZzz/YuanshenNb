import {expect,test} from "@playwright/test";
import {prepare} from "./empty-account";

test.use({reducedMotion:"reduce",deviceScaleFactor:0.5});
for(const width of [1440,1920,2560]) test("undo receipt "+width,async({page,isMobile})=>{
  test.skip(isMobile);
  await page.setViewportSize({width,height:1080});
  await page.clock.setFixedTime(new Date("2026-12-28T01:00Z"));
  await prepare(page,false,false);
  const errors:string[]=[];
  page.on("pageerror",e=>errors.push(e.message));
  const inserted={id:"new",title:"交付报告",startAt:"2026-12-28T02:00Z",endAt:"2026-12-28T03:15Z"};
  const unchanged={...inserted,id:"fixed",title:"固定会议",startAt:"2026-12-28T05:00Z",endAt:"2026-12-28T06:00Z"};
  const strategy="protect_deadline";
  const plan={strategy,recommended:true,optionHash:"hash",feasible:true,explanationTags:[],fatigueRiskLevel:"low",
    summary:"使用空闲时段",movedCount:0,deferredCount:0,recoveryMinutes:0,overdueRiskCount:0,energyMatchScore:80,
    diffItems:[inserted,unchanged].map((it,i)=>({title:it.title,op:i?"unchanged":"create",afterStartAt:it.startAt,afterEndAt:it.endAt,reasonLabel:i?"固定会议":"截止前完成"}))};
  const snapshot={strategy,id:"snap",localDay:"2026-12-28",appliedAt:"2026-12-28T01:00Z",afterItems:[inserted,unchanged],beforeItems:[unchanged]};
  let applied=false,reverted=false,undos=0;
  const api="**/api/v1/schedule/rescue/";
  await page.route(api+"history*",r=>r.fulfill({json:{snapshots:applied?[{...snapshot,status:reverted?"reverted":"applied"}]:[]}}));
  await page.route(api+"options",r=>r.fulfill({json:{baselineVersion:"v1",options:[plan]}}));
  await page.route(api+"apply",r=>{
    applied=true;
    return r.fulfill({json:{snapshotId:"snap",strategy,appliedItems:snapshot.afterItems}});
  });
  await page.route(api+"undo",r=>{
    expect(r.request().postDataJSON().snapshotId).toBe("snap");
    undos++;
    if(undos===1&&width!==1440){
      if(width===2560)reverted=true;
      return r.fulfill({status:409,json:{type:"about:blank",status:409,title:"Conflict",code:reverted?"ALREADY_REVERTED":"SNAPSHOT_RESTORE_CONFLICT",detail:"日程已变化"}});
    }
    if(width===1440&&undos===1)return r.abort();
    reverted=true;
    return r.fulfill({json:{status:"reverted",snapshotId:"snap"}});
  });
  await page.goto("/calendar?rescue=1");
  await page.getByLabel("紧急任务",{exact:true}).fill("交付报告");
  await page.getByRole("button",{name:"生成三套方案"}).click();
  await page.getByRole("button",{name:"确认调整日程"}).click();
  const toast=page.getByLabel("操作提示").filter({hasText:"已应用"}).first();
  await expect(toast).toContainText("新增 1 项",{timeout:2500});
  await toast.getByRole("button",{name:"撤销本次调整"}).click();
  const dialog=page.getByRole("dialog",{name:"撤销这次日程调整？"});
  await expect(dialog).toContainText("交付报告");
  await expect(dialog).not.toContainText("固定会议");
  expect(undos).toBe(0);
  const confirm=dialog.getByRole("button",{name:"确认撤销本次调整"});
  await confirm.evaluate(el=>{el.click();el.click()});
  if(width!==2560){
    await expect(dialog.getByRole("alert").first()).toBeVisible();
    expect(undos).toBe(1);
    await page.screenshot({path:"../../.appdata/qa/unified/history-"+width+".png"});
    if(width===1440)await confirm.click();
    else {
      await expect(confirm).toBeDisabled();
      await page.keyboard.press("Escape");
    }
  }
  await expect(dialog).toBeHidden();
  if(width!==1920)await expect(page.locator(".rescue-history")).toContainText("已撤销");
  expect(undos).toBe(width===1440?2:1);
  expect(errors).toEqual([]);
});

test("review distinguishes plan day and execution day",async({page,isMobile})=>{
  test.skip(isMobile);
  await page.setViewportSize({width:1920,height:1080});
  await page.clock.setFixedTime(new Date("2026-12-28T01:00Z"));
  await prepare(page,false,false);
  const item={id:"moved",title:"整理笔记",startAt:"2026-12-29T15:30Z",endAt:"2026-12-29T16:30Z",durationMinutes:60};
  const fixed={...item,id:"fixed",title:"固定会议",startAt:"2026-12-29T12:00Z",endAt:"2026-12-29T13:00Z"};
  const snapshot={id:"s",localDay:"2026-12-29",appliedAt:"2026-12-28T01:30Z",strategy:"minimize_changes",status:"applied",triggerReason:"urgent_task",
    beforeItems:[item,fixed],afterItems:[{...item,startAt:"2026-12-30T01:00Z",endAt:"2026-12-30T02:00Z"},fixed]};
  await page.route("**/rescue/history?*",r=>r.fulfill({json:{snapshots:[snapshot]}}));
  await page.goto("/review");
  const row=page.getByRole("row").filter({hasText:"查看调整"});
  await expect(row).toContainText("1 项日程",{timeout:3500});
  await expect(row).toContainText("2026-12-28");
  await row.getByRole("button").click();
  const drawer=page.getByRole("dialog",{name:"日程调整详情"});
  await expect(drawer).toContainText("2026-12-29 23:30–2026-12-30 00:30");
  await expect(drawer.getByText("固定会议")).toBeHidden();
  await page.screenshot({path:"../../.appdata/qa/unified/history-review-1920.png"});
  await drawer.locator("summary").press("Enter");
  await expect(drawer.getByText("固定会议")).toBeVisible();
});
