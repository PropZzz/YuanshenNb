import { expect, test, type BrowserContext } from "@playwright/test";
import path from "node:path";

// No real account, SMTP, API or live sync connection. Only the local UI bundle is requested.
test.use({ serviceWorkers: "block", reducedMotion: "reduce" });
async function installCalendar(context: BrowserContext, baseURL: string | undefined, timezone = "Asia/Shanghai") {
  const origin = new URL(baseURL!);
  if (!["127.0.0.1", "localhost"].includes(origin.hostname)) throw Error("Loopback UI required");
  const day = "2027-01-31", startAt = day + "T01:00:00Z";
  const user = { id:"self", displayName:"验收账号", themeMode:"light", timezone,
    email:"fixture@example.com", createdAt:startAt, updatedAt:startAt };
  const rows = ["planned", "completed"].map((status, index) => ({
    id:"local-" + index, title:"私密标题" + index, notes:"私密备注", userId:user.id, status, startAt,
    endAt:day+"T02:00:00Z", durationMinutes:60, category:"deep_work", cognitiveLoad:"medium",
    flexibility:"flexible", reminderMinutes:5, createdAt:startAt, updatedAt:startAt,
  }));
  let writes = 0;
  let dropReply = false;
  await context.routeWebSocket("**/*", () => {});
  await context.route("**/*", async route => {
    const req = route.request(), url = new URL(req.url()), target = url.pathname;
    if (url.origin !== origin.origin) return route.abort();
    if (!target.startsWith("/api/")) return route.continue();
    if (req.method() === "PATCH") {
      const row = rows.find(r => target.endsWith("/schedule/items/" + r.id));
      if (!row || req.headers()["x-expected-updated-at"] !== row.updatedAt)
        return route.fulfill({status:409,json:{code:"CONFLICT",detail:"版本已变化"}});
      const status = req.postDataJSON().status;
      if (status !== "cancelled") expect(req.headers()["x-require-conflict-free"]).toBe("true");
      row.status = status;
      row.updatedAt = day + "T03:00:00.12345" + (++writes) + "Z";
      if (dropReply) { dropReply = false; return route.abort("timedout"); }
      return route.fulfill({json:{item:row}});
    }
    const json = target.endsWith("auth/refresh") ? {accessToken:"local-fixture",user}
      : target.endsWith("auth/me") ? user
      : target.endsWith("/schedule/items") ? {items:rows.filter(r => r.status !== "cancelled" || url.searchParams.has("includeCancelled"))}
      : target.endsWith("rescue/history") ? {snapshots:[]} : {items:[]};
    if (target.includes("/energy/")) return route.fulfill({status:503,json:{detail:"模拟离线"}});
    return route.fulfill({json});
  });
  return {day, rows, get writes() { return writes; }, dropNext() { dropReply = true; }};
}

test("reload, distinguish private receipts, unwind tools and reconcile a second client", async ({ page, context, baseURL }, info) => {
  const fixture = await installCalendar(context, baseURL);
  const { day, rows } = fixture;
  const capture = async (name: string) => {
    await page.screenshot({path:path.resolve("../../.appdata/qa/impeccable-95",info.project.name+"-"+name+".png")});
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
  };
  const calendar = "/calendar?day="+day+"&view=day";
  const click = (name:string) => page.getByRole("button",{name,exact:true}).click();
  const history = page.locator(".recent-removals");
  for (const row of rows) {
    await page.goto(calendar+"&detail="+row.id);
    await click("删除日程");
    await click("确认删除");
    await expect(page).not.toHaveURL(/detail=/);
    await expect(history).toBeVisible();
  }
  await page.reload();
  await history.locator("summary").click();
  await expect(history).toContainText("原状态为计划中");
  await expect(history).toContainText("原状态为已完成");
  await expect(history).not.toContainText("私密");
  expect(await page.evaluate(() => sessionStorage.getItem("shixu:calendar-undo:v1"))).not.toContain("私密");
  await history.scrollIntoViewIfNeeded();
  await capture("history");

  // Another client restores the older row. This page must not issue a redundant update.
  const second = await context.newPage();
  await second.goto(calendar);
  await expect(second.locator(".calendar-toolbar")).toBeVisible();
  await expect(second.locator(".recent-removals")).toHaveCount(0);
  const code = await second.evaluate(async ({id,version}) => (await fetch("/api/v1/schedule/items/"+id,{
    method:"PATCH",headers:{"Content-Type":"application/json","X-Expected-Updated-At":version,"X-Require-Conflict-Free":"true"},
    body:JSON.stringify({status:"planned"}),
  })).status, {id:rows[0].id,version:rows[0].updatedAt});
  expect(code).toBe(200);
  await second.close();
  await page.bringToFront();
  await click("恢复");
  await expect(history.locator("summary")).toHaveCount(0);
  expect(fixture.writes).toBe(3);
  fixture.dropNext();
  await click("撤销删除");
  await expect(history.getByRole("alert")).toBeVisible();
  await expect(history).toContainText("已恢复的日程不会重复提交");
  await expect(page.getByText("日程已恢复，无需重复操作", {exact:true})).toHaveCount(0);
  await capture("lost-response");
  await click("重新核对并恢复");
  await expect(history).toHaveCount(0);
  expect(fixture.writes).toBe(4);
  expect(rows.map(r=>r.status)).toEqual(["planned","completed"]);

  await page.goto("/calendar?day="+day+"&view=week");
  const toggle = page.locator(".calendar-tools-toggle");
  await toggle.click();
  const filter = page.getByRole("button",{name:"筛选",exact:true});
  await filter.click();
  await page.keyboard.press("Escape");
  await expect(filter).toBeFocused();
  await expect(toggle).toHaveAttribute("aria-expanded","true");
  await page.keyboard.press("Escape");
  await expect(toggle).toBeFocused();
  await expect(toggle).toHaveAttribute("aria-expanded","false");
  await capture("escape");
});

test("cross-midnight drag preserves the whole item and its expected version", async ({page, context, baseURL}, info) => {
  const {rows, day} = await installCalendar(context, baseURL);
  rows.splice(1);
  const item = Object.assign(rows[0], {
    title:"跨夜复核", startAt:"2027-01-30T15:30:00Z", endAt:"2027-01-30T16:30:00Z",
  });
  const patches: {version?:string; startAt:string; endAt:string}[] = [];
  await page.route("**/api/v1/schedule/items/local-0", async route => {
    const req = route.request();
    if (req.method() !== "PATCH" || new URL(req.url()).origin !== new URL(baseURL!).origin) return route.abort();
    patches.push({...req.postDataJSON(), version:req.headers()["x-expected-updated-at"]});
    await route.fulfill({status:409,json:{code:"STALE_BASELINE_VERSION",status:409,title:"Conflict",detail:"版本已变化",type:"about:blank"}});
  });
  await page.goto("/calendar?day="+day+"&view=day");
  const event = page.locator('[data-item-id="local-0"]');
  await event.evaluate(e=>e.scrollIntoView({block:"center"}));
  const box = (await event.boundingBox())!;
  const x = box.x + box.width/2, y = box.y + 9;
  if (info.project.name === "mobile") {
    const cdp = await context.newCDPSession(page);
    const touch = (type:"touchStart"|"touchMove"|"touchEnd"|"touchCancel", delta = 0) =>
      cdp.send("Input.dispatchTouchEvent",{type,touchPoints:type==="touchEnd"||type==="touchCancel"?[]:[{x,y:y+delta}]});
    await touch("touchStart"); await touch("touchMove",32); await touch("touchCancel");
    expect(patches).toHaveLength(0);
    await event.evaluate(e=>e.scrollIntoView({block:"center"}));
    await touch("touchStart"); await touch("touchMove",32); await touch("touchMove",60);
    await expect(page.locator(".map-drag-move-preview")).toContainText("00:30–01:30");
    await touch("touchEnd");
  } else {
    await page.mouse.move(x,y); await page.mouse.down(); await page.mouse.move(x,y+60,{steps:5});
    await expect(page.locator(".map-drag-move-preview")).toContainText("00:30–01:30");
    await page.mouse.up();
  }
  await expect.poll(()=>patches.length,{timeout:2500}).toBe(1);
  expect(patches[0]).toEqual({startAt:"2027-01-30T16:30:00.000Z",endAt:"2027-01-30T17:30:00.000Z",version:item.updatedAt});
  await expect(event).toBeVisible();
  await expect(page.getByText(/本次调整未保存/)).toBeVisible();
  expect(patches).toHaveLength(1);
  await page.screenshot({path:path.resolve("../../.appdata/qa/unified",info.project.name+"-drag-conflict.png")});
});

test("dense overnight duplicates keep individual keyboard and touch targets", async ({page, context, baseURL}, info) => {
  const {rows, day} = await installCalendar(context, baseURL);
  const base = rows[0];
  rows.splice(0, rows.length, ...["东楼","南楼","西楼","北楼"].map((location,index)=>({
    ...base, id:"night-"+index, title:"夜间值班", notes:"地点："+location+"\n交接单 "+index,
    startAt:"2027-01-30T15:30:00Z",endAt:"2027-01-30T16:30:00Z",
  })));
  const mobile = info.project.name === "mobile";
  for (const view of ["day","week"]) {
    await page.goto("/calendar?day="+day+"&view="+view);
    const group = page.getByRole("button",{name:/2027-01-31 .*4 项重叠日程/});
    if (mobile) await group.tap();
    else await group.press("Enter");
    const choices = page.locator(".week-overlap-list button");
    await expect(choices).toHaveCount(4);
    await expect(choices.first()).toContainText("01-30 23:30 – 01-31 00:30");
    await expect(page.locator(".week-overlap-list")).toBeVisible();
    await page.screenshot({path:path.resolve("../../.appdata/qa/unified",info.project.name+"-"+view+"-overnight.png")});
    const choice = page.getByRole("button",{name:/西楼/});
    if (mobile) await choice.tap();
    else await choice.press("Enter");
    await expect(page).toHaveURL(/detail=night-2/);
    await expect(page.locator(".schedule-detail-notes")).toContainText("交接单 2");
    expect(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth)).toBe(true);
  }
});

test("fold editor preserves the second occurrence and the original revision", async ({page,context,baseURL},info) => {
  const {rows} = await installCalendar(context,baseURL,"America/New_York");
  rows.splice(1);
  const row = Object.assign(rows[0],{startAt:"2026-11-01T06:15:00.123456Z",endAt:"2026-11-01T07:15:00.123456Z",
    deadlineAt:"2026-11-01T06:55:00Z",title:"回拨校验"});
  let payload, version;
  await page.route("**/api/v1/schedule/items/local-0",async route=>{
    const request = route.request();
    if (new URL(request.url()).origin !== new URL(baseURL!).origin) return route.abort();
    if (request.method()==="PATCH") {
      payload = request.postDataJSON();
      version = request.headers()["x-expected-updated-at"];
    }
    await route.fulfill({json:{item:row}});
  });
  await page.goto("/calendar?day=2026-11-01&view=day&detail=local-0");
  await page.getByRole("button",{name:"编辑日程"}).click();
  const duration=page.getByLabel("时长（分钟）");
  await expect(duration).toHaveValue("60",{timeout:3000});
  await duration.scrollIntoViewIfNeeded();
  await page.screenshot({path:path.resolve("../../.appdata/qa/unified",info.project.name+"-fold.png")});
  await page.getByLabel("日程标题").fill("仅改标题");
  await page.getByRole("button",{name:"保存修改"}).click();
  await expect.poll(()=>payload).toMatchObject({title:"仅改标题",startAt:row.startAt,endAt:row.endAt,deadlineAt:row.deadlineAt});
  expect(version).toBe(row.updatedAt);
});

test("choose an earlier occurrence and calculate a duration across the fold", async ({page,context,baseURL}) => {
  const {rows} = await installCalendar(context, baseURL, "America/New_York");
  rows.splice(1);
  Object.assign(rows[0], {startAt:"2026-11-01T06:15:00Z",endAt:"2026-11-01T07:15:00Z"});
  await page.goto("/calendar?day=2026-11-01&view=day&detail=local-0");
  await page.getByRole("button",{name:"编辑日程"}).click();
  const start = page.getByRole("combobox",{name:/开始时间出现两次/});
  await start.click();
  await page.getByRole("option",{name:/第 1 次/}).click();
  const duration = page.getByLabel("时长（分钟）");
  await expect(duration).toHaveValue("120");
  await duration.fill("60");
  await expect(page.getByLabel("结束时间",{exact:true})).toHaveValue("2026-11-01T01:15");
  await expect(page.getByRole("combobox",{name:/结束时间出现两次/})).toContainText("第 2 次");
  await expect(duration).toHaveValue("60");
});

test("fold ICS preview and submission distinguish two occurrences",async ({page,context,baseURL},info)=>{
  const {rows}=await installCalendar(context,baseURL,"Europe/Berlin");
  rows.splice(0);
  const writes: string[]=[];
  await page.route("**/api/v1/schedule/items",async route=>{
    const req=route.request();
    if(req.method()!=="POST" || new URL(req.url()).origin!==new URL(baseURL!).origin) return route.fallback();
    const payload=req.postDataJSON();
    writes.push(payload.startAt);
    await route.fulfill({status:201,json:{item:{...payload,id:"fold-"+writes.length}}});
  });
  await page.goto("/calendar?day=2026-10-25&view=day&import=1");
  const events=[";TZID=Europe/Berlin:20261025T021517",":20261025T011517Z"]
    .map(time=>`BEGIN:VEVENT\r\nSUMMARY:值班\r\nDTSTART${time}\r\nDURATION:PT30M\r\nEND:VEVENT`).join("\r\n");
  await page.getByLabel("导入文件").setInputFiles({name:"fold.ics",mimeType:"text/calendar",buffer:Buffer.from("BEGIN:VCALENDAR\r\n"+events+"\r\nEND:VCALENDAR")});
  const preview=page.locator(".calendar-import-preview");
  await expect(preview).toContainText("02:15:17 UTC+02:00");
  await expect(preview).toContainText("02:15:17 UTC+01:00");
  await preview.scrollIntoViewIfNeeded();
  await page.screenshot({path:path.resolve("../../.appdata/qa/unified",info.project.name+"-fold-import.png")});
  await page.getByRole("button",{name:/确认导入/}).click();
  await expect.poll(()=>writes).toEqual(["2026-10-25T00:15:17.000Z","2026-10-25T01:15:17.000Z"]);
});

test("fold drag preserves the second occurrence",async ({page,context,baseURL},info)=>{
  const {rows}=await installCalendar(context,baseURL,"America/New_York");
  rows.splice(1);
  const row=Object.assign(rows[0],{startAt:"2026-11-01T06:10:00Z",endAt:"2026-11-01T06:40:00Z",durationMinutes:30});
  let patch;
  await page.route("**/api/v1/schedule/items/local-0",async route=>{
    const req=route.request();
    if(new URL(req.url()).origin!==new URL(baseURL!).origin) return route.abort();
    if(req.method()==="PATCH") patch={...req.postDataJSON(),version:req.headers()["x-expected-updated-at"]};
    await route.fulfill({json:{item:row}});
  });
  await page.goto("/calendar?day=2026-11-01&view=day");
  const event=page.locator('[data-item-id="local-0"]');
  await event.evaluate(e=>e.scrollIntoView({block:"center"}));
  const box=(await event.boundingBox())!;
  const x=box.x+box.width/2,y=box.y+9;
  if(info.project.name==="mobile"){
    const cdp=await context.newCDPSession(page);
    await cdp.send("Input.dispatchTouchEvent",{type:"touchStart",touchPoints:[{x,y}]});
    await cdp.send("Input.dispatchTouchEvent",{type:"touchMove",touchPoints:[{x,y:y+20}]});
    await cdp.send("Input.dispatchTouchEvent",{type:"touchEnd",touchPoints:[]});
  }else{
    await page.mouse.move(x,y);await page.mouse.down();await page.mouse.move(x,y+20,{steps:4});await page.mouse.up();
  }
  await expect.poll(()=>patch).toEqual({startAt:"2026-11-01T06:30:00.000Z",endAt:"2026-11-01T07:00:00.000Z",version:row.updatedAt});
});

test("retry import replays only the row committed before a 503",async ({page,context,baseURL})=>{
  await installCalendar(context,baseURL);
  const keys:(string|null)[]=[];
  const stored=new Map<string,string>();
  await page.route("**/api/v1/schedule/items",async route=>{
    const req=route.request();
    if(req.method()!=="POST"||new URL(req.url()).origin!==new URL(baseURL!).origin) return route.fallback();
    const key=req.headers()["idempotency-key"]??null;
    keys.push(key);
    const id=key&&stored.get(key)||"row-"+keys.length;
    stored.set(key??id,id);
    if(keys.length===2) return route.fulfill({status:503,json:{code:"SERVICE_UNAVAILABLE",status:503,title:"Service Unavailable",detail:"请稍后重试",type:"about:blank"}});
    await route.fulfill({status:keys.length===3?200:201,json:{item:{...req.postDataJSON(),id}}});
  });
  await page.goto("/calendar?day=2026-11-20&import=1");
  await page.getByLabel("导入文件").setInputFiles({name:"two.csv",mimeType:"text/csv",buffer:Buffer.from("标题,日期,开始时间,结束时间\n甲,2026-11-20,09:00,10:00\n乙,2026-11-20,11:00,12:00")});
  await page.getByRole("button",{name:/确认导入/}).click();
  await page.getByRole("button",{name:/重试失败条目/}).click();
  await expect(page.getByText(/已成功导入 2 条/)).toBeVisible();
  expect(stored.size).toBe(2);
  expect(keys).toHaveLength(3);
  expect(keys[1]).toBeTruthy();
  expect(keys[0]).not.toBe(keys[1]);
  expect(keys[2]).toBe(keys[1]);
});

test("retry import course excludes only the ambiguous Sunday",async({page,context,baseURL},info)=>{
  await installCalendar(context,baseURL,"America/New_York");
  const starts:string[]=[];
  await page.route("**/api/v1/schedule/items",async route=>{
    const req=route.request();
    if(req.method()!=="POST"||new URL(req.url()).origin!==new URL(baseURL!).origin)return route.fallback();
    starts.push(req.postDataJSON().startAt);
    await route.fulfill({status:201,json:{item:{...req.postDataJSON(),id:"course"}}});
  });
  await page.goto("/calendar?day=2026-10-26&import=1");
  await page.getByLabel("导入文件").setInputFiles({name:"course.tsv",mimeType:"text/tab-separated-values",buffer:Buffer.from("课程名称\t星期\t周次\t节次\n值班\t周日\t1-2\t1-2")});
  await page.getByText("调整第1周日期",{exact:true}).click();
  await page.getByLabel("学期第一周周一",{exact:true}).fill("2026-10-26");
  await page.getByLabel("第 1-2 节开始时间",{exact:true}).fill("01:15");
  await page.getByLabel("第 1-2 节结束时间",{exact:true}).fill("02:15");
  const preview=page.locator(".calendar-import-preview");
  await expect(preview).toContainText("2026-11-01");
  await expect(preview).toContainText("偏移");
  await expect(preview.locator(".has-error input")).toBeDisabled();
  await preview.scrollIntoViewIfNeeded();
  await page.screenshot({path:path.resolve("../../.appdata/qa/unified",info.project.name+"-course-retry.png")});
  await page.getByRole("button",{name:/确认导入/}).click();
  await expect(page.getByText(/已成功导入 1 条/)).toBeVisible();
  expect(starts).toEqual(["2026-11-08T06:15:00.000Z"]);
});

test("picker stability in course import", async ({page,context,baseURL},info)=>{
  await installCalendar(context,baseURL);
  await page.goto("/calendar?day=2026-10-26&import=1");
  await page.getByLabel("导入文件").setInputFiles({name:"course.tsv",mimeType:"text/tab-separated-values",buffer:Buffer.from("课程名称\t星期\t周次\t节次\n数学\t周一\t1-2\t1-2\n物理\t周二\t1-2\t3-4\n英语\t周三\t1-2\t5-6")});
  await page.getByText("调整第1周日期",{exact:true}).click();
  const time=page.getByLabel("第 1-2 节开始时间",{exact:true});
  await time.fill("08:30");
  await expect(time).toHaveCSS("outline-style","none");
  await expect(time.locator("..")).toHaveCSS("outline-style","solid");
  await page.screenshot({path:path.resolve("../../.appdata/qa/unified",info.project.name+"-section.png")});
  await page.getByRole("button",{name:"选择第 1-2 节开始时间",exact:true}).click();
  await expect(page.getByRole("listbox",{name:"分钟"})).toBeVisible();
  await page.screenshot({path:path.resolve("../../.appdata/qa/unified",info.project.name+"-time.png")});
  await expect(page.getByRole("option",{name:"30 分",exact:true})).toBeInViewport();
  const minutes=page.getByRole("listbox",{name:"分钟"});
  const beforeWheel=await minutes.evaluate(e=>e.scrollTop);
  await minutes.hover();
  await page.mouse.wheel(0,120);
  await expect.poll(()=>minutes.evaluate(e=>e.scrollTop)).toBeGreaterThan(beforeWheel);
  await minutes.press("ArrowDown");
  await expect(page.getByRole("option",{name:"31 分",exact:true})).toBeInViewport();
  await page.getByRole("button",{name:"确认时间"}).click();
  await expect(time).toHaveValue("08:31");
  await page.getByRole("button",{name:"选择学期第一周周一日期"}).click();
  await page.getByRole("combobox",{name:"年份"}).click();
  const list=page.locator(".ui-select-menu[data-floating-open=true] .ui-floating-list");
  await expect(list).toBeVisible();
  await expect(list.getByRole("option",{selected:true})).toBeInViewport();
  const top=await list.evaluate(e=>e.scrollTop);
  const box=(await list.boundingBox())!;
  await page.mouse.move(box.x+40,box.y+36);
  await page.mouse.move(box.x+40,box.y+42,{steps:5});
  expect(await list.evaluate(e=>e.scrollTop)).toBe(top);
  await page.getByRole("option",{name:"2027 年",exact:true}).click();
  await page.getByRole("combobox",{name:"月份"}).click();
  await page.getByRole("option",{name:"11 月",exact:true}).click();
  await page.locator('[data-calendar-day="2027-11-01"]').click();
  await page.getByRole("button",{name:"确认日期"}).click();
  await expect(page.getByLabel("学期第一周周一",{exact:true})).toHaveValue("2027-11-01");
});
