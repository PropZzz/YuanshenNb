import { readFile } from "node:fs/promises";
import { expect, test } from "@playwright/test";
import { emptyReviewSummary } from "../src/features/review/__fixtures__/summary";

async function mockReview(page: import("@playwright/test").Page, state: { fail:boolean }) {
  const user = {id:"review-demo",displayName:"测试",email:"review@example.com",timezone:"Asia/Shanghai",themeMode:"light"};
  await page.route("**/api/v1/**",route=>{
    const url=new URL(route.request().url()), path=url.pathname;
    if(path.endsWith("/schedule/items") && state.fail) return route.fulfill({status:503,json:{title:"Unavailable",status:503,code:"SERVICE_UNAVAILABLE",detail:"日程加载失败"}});
    const json=path.endsWith("/refresh") ? {user,accessToken:"fixture"} : path.endsWith("/me") ? user
      : path.endsWith("/review/summary") ? emptyReviewSummary(url.searchParams.get("from")!,url.searchParams.get("to")!)
      : path.endsWith("/rescue/history") ? {snapshots:[]} : path.endsWith("/workspaces") ? {workspaces:[]}
      : path.endsWith("/energy/today") ? {score:75,hourlyCurve:[],focusShields:[]} : {items:[]};
    return route.fulfill({status:path.endsWith("/ws-ticket")?503:200,json});
  });
}

test("review recovers missing details and keeps weekly drafts separate", async ({page},info) => {
  const state = {fail:true};
  await mockReview(page,state);
  await page.addInitScript(() => {
    const key = "shixu:local-workspace:v1:review-demo";
    if (!localStorage.getItem(key)) localStorage.setItem(key, JSON.stringify({
      version:1, tasks:[], goals:[], drafts:{reviewNote:"未归档内容"}
    }));
  });
  await page.goto("/review");
  const button=(name:string)=>page.getByRole("button",{name,exact:true});
  const retry=button("重试加载日程明细");
  await expect(retry).toBeVisible({timeout:20000});
  await expect(button("导出报告")).toBeDisabled();
  await retry.scrollIntoViewIfNeeded();
  await page.screenshot({path:"../../.appdata/qa/unified/review-retry-"+info.project.name+".png"});
  state.fail=false;
  await retry.click();
  await expect(button("导出报告")).toBeEnabled();
  const note=page.getByRole("textbox",{name:"复盘笔记",exact:true});
  await expect(note).toHaveValue("");
  await page.getByText("查看未归档的旧笔记").click();
  await button("复制到本周期").click();
  await expect(note).toHaveValue("未归档内容");
  await note.fill("本周完成阅读");
  await button("保存本机笔记").click();
  await button("上个周期").click();
  await expect(note).toHaveValue("");
  await note.fill("上周未保存的想法");
  await button("下个周期").click();
  await expect(note).toHaveValue("本周完成阅读");
  await button("上个周期").click();
  await expect(note).toHaveValue("上周未保存的想法");
  const download = page.waitForEvent("download");
  await button("导出报告").click();
  const report = JSON.parse(await readFile(await (await download).path(), "utf8"));
  expect(report.note).toBe("上周未保存的想法");
  await page.reload();
  await expect(note).toHaveValue("本周完成阅读");
  expect(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth)).toBe(true);
});

test("review searches the selected period and retries the same cursor", async ({page},info) => {
  await mockReview(page,{fail:false});
  let failPage=true;
  const cursors:string[]=[];
  await page.route("**/review/summary?*",route=>{
    const params=new URL(route.request().url()).searchParams;
    const summary=emptyReviewSummary(params.get("from")!,params.get("to")!);
    summary.rescue.totalCount=2;
    return route.fulfill({json:summary});
  });
  await page.route("**/rescue/history?*",route=>{
    const params=new URL(route.request().url()).searchParams;
    const day=params.get("from"), cursor=params.get("cursor");
    if (!day || !params.get("to")) return route.fulfill({status:400});
    if (cursor) cursors.push(cursor);
    if (cursor && failPage) return route.fulfill({status:503,json:{}});
    const item={id:"reading",title:"阅读笔记",startAt:day+"T03:00:00Z",endAt:day+"T04:00:00Z",durationMinutes:60};
    const record={id:cursor||"first",localDay:day,appliedAt:day+"T02:00:00Z",strategy:"minimize_changes",
      triggerReason:"urgent_task",status:"applied",beforeItems:cursor?[item]:[],afterItems:[{...item,title:"整理资料"}]};
    return route.fulfill({json:{snapshots:[record],nextCursor:cursor?undefined:"next+page"}});
  });
  await page.goto("/review");
  const search=page.getByRole("searchbox",{name:"搜索日程或方案"});
  await search.fill("阅读");
  await page.getByText("加载更早记录",{exact:true}).click();
  const retry=page.getByText("重试加载更早记录",{exact:true});
  await expect(retry).toBeVisible();
  failPage=false;
  await retry.click();
  const open=page.getByRole("button",{name:"查看调整"});
  await expect(open).toHaveCount(1);
  await page.locator(".legacy-audit").evaluate(el=>el.scrollIntoView({block:"center"}));
  await page.screenshot({path:"../../.appdata/qa/unified/review-history-"+info.project.name+".png"});
  await expect(open).toBeInViewport();
  await open.click();
  await expect(page.getByRole("dialog").getByText("阅读笔记")).toBeVisible();
  await page.keyboard.press("Escape");
  await search.press("Escape");
  await expect(open).toHaveCount(2);
  expect(new Set(cursors)).toEqual(new Set(["next+page"]));
});
