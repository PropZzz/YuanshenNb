import {expect,test} from "@playwright/test";
import {prepare} from "./empty-account";

test.use({reducedMotion:"reduce",deviceScaleFactor:0.5});
for (const width of [1440,1920,2560]) test("urgent preview "+width,async({page,isMobile})=>{
  test.skip(isMobile);
  await page.setViewportSize({width,height:1080});
  await page.clock.setFixedTime(new Date("2026-12-28T01:00:00Z"));
  await prepare(page,false,false);
  const calls:string[]=[];
  const options=["protect_deadline","protect_recovery","minimize_changes"].map((strategy,i)=>({
    strategy,optionHash:strategy,recommended:i===0,feasible:i!==2,movedCount:1,deferredCount:0,
    recoveryMinutes:0,overdueRiskCount:0,energyMatchScore:82,explanationTags:[],fatigueRiskLevel:"low",
    summary:i===2?"与固定会议冲突":"调整一项日程，在截止前完成",
    diffItems:i===2?[]:[
      {op:"move",title:"客户反馈整理",beforeStartAt:"2026-12-28T02:00Z",beforeEndAt:"2026-12-28T03:00Z",afterStartAt:"2026-12-28T03:15Z",afterEndAt:"2026-12-28T04:15Z",reasonLabel:"为紧急任务腾出时间"},
      {op:"create",title:"提交紧急报告",afterStartAt:"2026-12-28T02:00Z",afterEndAt:"2026-12-28T03:15Z",reasonLabel:"在截止前插入"},
    ],
  }));
  await page.route("**/api/v1/schedule/rescue/options",r=>r.fulfill({json:{baselineVersion:"v1",options}}));
  await page.route("**/api/v1/schedule/rescue/apply",r=>{
    calls.push(r.request().headers()["idempotency-key"]+r.request().postData());
    if(width===2560)return r.fulfill({status:409,json:{code:"STALE_BASELINE_VERSION",status:409,title:"Conflict",detail:"版本已变化",type:"about:blank"}});
    return r.fulfill({status:503,json:{detail:"临时故障，请重试",status:503}});
  });
  await page.goto("/calendar");
  await page.getByRole("button",{name:"紧急救援",exact:true}).click();
  await page.getByLabel("紧急任务",{exact:true}).fill("提交紧急报告");
  await page.getByLabel("最晚完成时间",{exact:true}).fill("2026-12-28T18:00");
  await page.getByRole("button",{name:"生成三套方案"}).click();
  const stage=page.locator(".rescue-staging-bar");
  await stage.waitFor({timeout:5500});
  await stage.evaluate(el=>el.scrollIntoView({block:"center"}));
  await page.screenshot({path:"../../.appdata/qa/unified/urgent-"+width+"-after.png"});
  expect(calls).toHaveLength(0);
  await expect(stage.getByText("在截止前插入")).toBeVisible();
  const confirm=stage.getByRole("button",{name:"确认调整日程"});
  const choices=stage.locator(".rescue-option");
  await choices.nth(2).press("Enter");
  await expect(confirm).toBeDisabled();
  await choices.first().press("Space");
  expect(calls).toHaveLength(0);
  if(width===1440){
    await page.goBack();
    await expect(stage).toBeHidden({timeout:2000});
    expect(calls).toHaveLength(0);
    await page.getByRole("button",{name:"紧急救援",exact:true}).click();
    await page.getByRole("button",{name:"生成三套方案"}).click();
    await stage.getByRole("button",{name:"保留原日程"}).press("Enter");
    await expect(stage).toBeHidden();
    expect(calls).toHaveLength(0);
    return;
  }
  await confirm.evaluate(el=>{el.click();el.click()});
  await expect(stage.getByRole("alert").first()).toBeVisible();
  expect(calls).toHaveLength(1);
  if(width===2560){
    await choices.nth(1).click();
    await expect(confirm).toBeDisabled();
    await stage.getByRole("button",{name:"重新计算最新方案"}).click();
    await expect(confirm).toBeEnabled();
    await page.clock.setFixedTime(new Date("2026-12-31T01:00:00Z"));
    await confirm.click();
    await expect(confirm).toBeDisabled();
    await expect(stage.getByText(/已过截止时间/)).toBeVisible();
    expect(calls).toHaveLength(1);
    return;
  }
  await confirm.click();
  await expect.poll(()=>calls.length).toBe(2);
  expect(calls[0]).toEqual(calls[1]);
});
