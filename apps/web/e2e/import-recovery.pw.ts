import {expect,test} from "@playwright/test";
import {prepare} from "./empty-account";

for(const source of ["file","ics"])test(source+" lost second response pauses the batch and only retries the original operation",async({page},info)=>{
  await prepare(page,false,false);
  const calls:{key:string,body:string}[]=[];
  const saved=new Map<string,string>();
  await page.route("**/api/v1/schedule/items",async route=>{
    const req=route.request();
    if(req.method()!=="POST")return route.fallback();
    const key=req.headers()["idempotency-key"],body=req.postData()!;
    calls.push({key,body});
    if(!saved.has(key))saved.set(key,body);
    if(calls.length===2)return route.abort("connectionreset");
    return route.fulfill({json:{item:{id:key}}});
  });
  if(source==="ics"){
    await page.goto("/integrations");
    await page.getByRole("button",{name:/ICS 日历/}).click();
    const events=["早读","午间讨论","整理笔记"].map((title,i)=>{
      const hour=10+2*i;
      return `BEGIN:VEVENT\nSUMMARY:${title}\nDTSTART:20261120T${hour}0000Z\nDTEND:20261120T${hour+1}0000Z\nEND:VEVENT`;
    });
    await page.getByLabel("导入日历或协同消息").fill(["BEGIN:VCALENDAR",...events,"END:VCALENDAR"].join("\n"));
    await page.getByRole("button",{name:"解析 ICS 文本"}).click();
  }else{
    await page.goto("/calendar?import=1");
    const file={name:"demo.csv",mimeType:"text/csv",buffer:Buffer.from("标题,日期,开始时间,结束时间\n早读,2026-11-20,09:00,10:00\n午间讨论,2026-11-20,11:00,12:00\n整理笔记,2026-11-20,14:00,15:00")};
    await page.getByLabel("导入文件").setInputFiles(file);
  }
  const submit=page.getByRole("button",{name:/确认导入/});
  await submit.click();
  const retry=page.getByRole("button",{name:/单独重试.*午间讨论/});
  await expect(retry).toBeEnabled({timeout:3000});
  await expect(submit).toBeDisabled();
  await retry.scrollIntoViewIfNeeded();
  await page.screenshot({animations:"disabled",path:"../../.appdata/qa/unified/import-paused-"+source+"-"+info.project.name+".png"});
  expect(calls).toHaveLength(2);
  await retry.dblclick();
  await expect(submit).toBeEnabled();
  expect(calls).toHaveLength(3);
  expect(calls[1].key).toBeTruthy();
  expect(calls[2]).toEqual(calls[1]);
  expect(saved.size).toBe(2);
  await submit.click();
  await expect(page.getByText(/已成功导入 3 条/)).toBeVisible();
  expect(calls.map(c=>JSON.parse(c.body).title)).toEqual(["早读","午间讨论","午间讨论","整理笔记"]);
  expect(saved.size).toBe(3);
});
