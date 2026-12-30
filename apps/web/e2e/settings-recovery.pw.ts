import {test,expect} from "@playwright/test";
import {prepare} from "./empty-account";

for(const width of [1440,1920])test("settings preserve drafts and keyboard recovery at "+width,async({page},info)=>{
  test.skip(info.project.name!=="desktop");
  await page.setViewportSize({width,height:1000});
  await prepare(page,false,false);
  await page.route("**/api/v1/energy/profile",route=>route.fulfill({json:{userId:"owner",chronotype:"balanced",workStartMinute:540,workEndMinute:1080,minRecoveryBufferMin:15,preferredFocusWindows:[]}}));
  let attempts=0;
  await page.route("**/api/v1/auth/me",route=>{
    if(route.request().method()!=="PATCH")return route.fallback();
    return route.fulfill({json:++attempts===1?{id:"owner"}:{id:"owner",email:"owner@example.com",themeMode:"light",...route.request().postDataJSON()}});
  });
  await page.goto("/settings");
  const name=page.getByLabel("显示名称"), zone=page.getByLabel("所在时区");
  await name.fill("新名称");
  await zone.fill("asia/tokyo");
  await zone.press("Escape");
  const save=page.getByRole("button",{name:"保存账户信息"});
  await save.press("Enter");
  await expect(page.getByText(/未能确认保存结果/)).toBeVisible();
  await expect(name).toHaveValue("新名称");
  await page.screenshot({path:"../../.appdata/qa/unified/settings-"+width+".png",animations:"disabled"});
  await save.press("Enter");
  await expect(page.getByText("账户信息已保存")).toBeVisible();
  await expect(zone).toHaveValue("Asia/Tokyo");
  expect(attempts).toBe(2);
  const jumps=page.getByRole("navigation",{name:"设置分区"});
  await expect(jumps).toBeVisible();
  await jumps.getByRole("link",{name:"工作与休息"}).press("Enter");
  await expect(page.locator("#settings-rhythm")).toBeFocused();
  await page.keyboard.press("Tab");
  await expect(page.locator("#settings-rhythm :focus")).toBeVisible();
  expect(await page.evaluate(()=>document.documentElement.scrollWidth)).toBeLessThanOrEqual(width);
});

for(const width of [1440,1920,2560]) test("rhythm bounds and keyboard correction "+width, async({page,isMobile})=>{
  test.skip(isMobile);
  await page.setViewportSize({width,height:1080});
  await prepare(page,false,false);
  const writes:unknown[]=[];
  const profile={userId:"owner",chronotype:"balanced",workStartMinute:600,workEndMinute:1080,minRecoveryBufferMin:15,preferredFocusWindows:[]};
  await page.route("**/api/v1/energy/profile",route=>{
    const req=route.request();
    if(req.method()==="PUT")writes.push(req.postDataJSON());
    return route.fulfill({json:{...profile,...(req.method()==="PUT"?req.postDataJSON():{})}});
  });
  await page.goto("/settings");
  await page.getByRole("button",{name:"添加专注时段"}).press("Enter");
  const start=page.getByLabel("专注时段 1 开始",{exact:true});
  await start.fill("09:00");
  await page.getByLabel("专注时段 1 结束",{exact:true}).fill("12:00");
  const save=page.getByRole("button",{name:"保存作息"});
  await save.press("Enter");
  await expect(page.getByText(/专注时段 1 需在工作时间内/)).toBeVisible();
  expect(writes).toHaveLength(0);
  await page.locator("#settings-rhythm").evaluate(el=>el.scrollIntoView({block:"center"}));
  await page.screenshot({path:"../../.appdata/qa/unified/rhythm-"+width+".png",animations:"disabled"});
  await start.fill("10:00");
  await save.press("Enter");
  await expect(page.getByText("作息已保存")).toBeVisible();
  expect(writes).toHaveLength(1);
});
