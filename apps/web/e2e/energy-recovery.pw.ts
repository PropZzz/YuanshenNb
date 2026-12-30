import {expect,test,type Page} from "@playwright/test";

async function prepare(page:Page){
  const user={id:"energy-demo",displayName:"测试",email:"demo@example.com",timezone:"Asia/Shanghai",themeMode:"light"};
  const state={fail:true,days:[] as string[]};
  await page.clock.install({time:new Date("2026-11-19T15:59:10Z")});
  await page.route("**/api/v1/**",route=>{
    const url=new URL(route.request().url()), path=url.pathname;
    if(path.endsWith("/energy/today")){
      const day=url.searchParams.get("day")!;
      state.days.push(day);
      if(state.fail)return route.fulfill({status:503,json:{type:"about:blank",code:"SERVICE_UNAVAILABLE",status:503,title:"Unavailable",detail:"精力预测暂不可用"}});
      return route.fulfill({json:{localDay:day,timezone:user.timezone,computedAt:day+"T02:00:00Z",score:65,tier:"steady",dataFreshness:"baseline_only",
        drivers:{summary:"节律估算",sleepRecoveryScore:60,autonomicDeltaScore:0,circadianScore:5,cognitiveLoadDrainScore:0,recoveryBufferBonusScore:0},
        diagnostics:{baselineReadyDays:0},hourlyCurve:[{hourStartAt:day+"T02:00:00Z",score:65,tier:"steady"}],focusShields:[]}});
    }
    const json=path.endsWith("/refresh")?{user,accessToken:"fixture"}:path.endsWith("/me")?user
      :path.endsWith("/workspaces")?{workspaces:[]}:path.endsWith("/rescue/history")?{snapshots:[]}:{items:[]};
    return route.fulfill({status:path.endsWith("/ws-ticket")?503:200,json});
  });
  return state;
}

test("mood draft survives energy retry and local midnight",async({page},info)=>{
  const state=await prepare(page);
  await page.goto("/energy");
  const note=page.getByLabel("添加状态笔记");
  await page.getByText("精力预测暂不可用").first().waitFor();
  await note.fill("明天读完第三章");
  await page.evaluate(()=>window.scrollTo(0,0));
  await page.screenshot({path:"../../.appdata/qa/unified/energy-recovery-"+info.project.name+".png"});
  state.fail=false;
  await page.getByRole("button",{name:"重新加载",exact:true}).click();
  await expect(page.getByRole("meter",{name:"个人精力电量"})).toBeVisible();
  await expect(note).toHaveValue("明天读完第三章");
  await page.clock.fastForward(60000);
  await expect.poll(()=>state.days.at(-1)).toBe("2026-11-20");
  await expect(note).toHaveValue("明天读完第三章");
  expect(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth)).toBe(true);
});

test("calendar retries the selected day's prediction in place",async({page},info)=>{
  const state=await prepare(page);
  await page.goto("/calendar?day=2026-11-22&view=day");
  const retry=page.getByRole("button",{name:"重试精力预测"});
  await expect(retry).toBeVisible({timeout:6000});
  await page.screenshot({path:"../../.appdata/qa/unified/calendar-energy-"+info.project.name+".png"});
  state.fail=false;
  if(info.project.name==="mobile")await retry.tap();
  else await retry.press("Enter");
  await expect(retry).toBeHidden();
  await expect(page.getByText("所选日期的精力预测暂不可用。")).toHaveCount(0);
  await expect.poll(()=>state.days.at(-1)).toBe("2026-11-22");
  await expect(page).toHaveURL(/day=2026-11-22/);
});

test("calendar drops late failures after changing day", async ({page})=>{
  const state=await prepare(page);
  state.fail=false;
  let release!:()=>void;
  const hold=new Promise<void>(resolve=>{ release=resolve; });
  let held=false;
  await page.route("**/energy/today?*",async route=>{
    if(new URL(route.request().url()).searchParams.get("day")!=="2026-11-22")return route.fallback();
    held=true;
    await hold;
    await route.fulfill({status:503,json:{detail:"旧日期读取失败"}});
  });
  try {
    await page.goto("/calendar?day=2026-11-22&view=day");
    await expect.poll(()=>held).toBe(true);
    await page.getByRole("button",{name:"下一天",exact:true}).click();
    await expect.poll(()=>state.days.includes("2026-11-23")).toBe(true);
  } finally { release(); }
  await expect(page).toHaveURL(/day=2026-11-23/);
  await expect(page.getByRole("button",{name:"重试精力预测"})).toHaveCount(0);
});
