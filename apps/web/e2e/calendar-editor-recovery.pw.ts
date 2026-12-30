import {expect,test} from "@playwright/test";

for(const edit of [false,true]) test("calendar editor retries "+(edit?"edit":"new")+" without losing input",async({page},info)=>{
  const mobile=info.project.name==="mobile";
  const user={id:"editor",displayName:"日历验收",email:"editor@example.com",timezone:"Asia/Shanghai",themeMode:"light"};
  const day="2026-12-11", stamp=day+"T01:00:00.123456Z";
  const item={id:"meeting",userId:user.id,title:"团队讨论",notes:"",category:"routine",cognitiveLoad:"low",flexibility:"flexible",
    startAt:day+"T02:00:00Z",endAt:day+"T03:00:00Z",durationMinutes:60,status:"planned",reminderMinutes:0,createdAt:stamp,updatedAt:stamp};
  const writes:{key:string;body:unknown}[]=[];
  await page.route("**/api/v1/**",route=>{
    const req=route.request(),url=new URL(req.url()),path=url.pathname;
    if(path.includes("/schedule/items") && ["POST","PATCH"].includes(req.method())){
      writes.push({key:req.headers()[edit?"x-expected-updated-at":"idempotency-key"],body:req.postDataJSON()});
      if(writes.length===1)return route.fulfill({status:503,json:{type:"about:blank",status:503,code:"SERVICE_UNAVAILABLE",title:"Service Unavailable",detail:"保存结果未确认，请重试。"}});
      return route.fulfill({json:{item:{...item,...req.postDataJSON()},baselineVersion:"v2",baselineLocalDay:day}});
    }
    const json=path.endsWith("/refresh")?{user,accessToken:"fixture"}:path.endsWith("/me")?user
      :path.endsWith("/schedule/items")?{items:edit?[item]:[],baselineVersion:"v1",baselineLocalDay:day}
      :path.endsWith("/workspaces")?{workspaces:[]}:path.endsWith("/rescue/history")?{snapshots:[]}
      :path.endsWith("/energy/today")?{score:75,hourlyCurve:[],focusShields:[],localDay:day}:{items:[]};
    return route.fulfill({status:path.endsWith("/ws-ticket")?503:200,json});
  });
  await page.goto("/calendar?day="+day+"&view=day&"+(edit?"new=1&edit=meeting":"new=1"));
  const drawer=page.getByRole("dialog",{name:edit?"编辑日程":"新增日程",exact:true});
  await expect(drawer).toHaveAttribute("data-motion-state","open");
  const title=drawer.getByLabel("日程标题",{exact:true}), save=drawer.getByRole("button",{name:edit?"保存修改":"保存日程",exact:true});
  await title.fill("周五讨论");
  await page.keyboard.press("Escape");
  await page.getByRole("button",{name:"继续编辑"}).click();
  await expect(title).toHaveValue("周五讨论");
  await save.click();
  await expect(drawer.getByText("保存结果未确认，请重试。")).toBeVisible();
  await expect(title).toHaveValue("周五讨论");
  await drawer.locator(".schedule-note-options summary").click();
  const notes=drawer.locator("textarea[name=notes]");
  await notes.fill("核对议题");
  await notes.fill("");
  if(mobile) await page.evaluate(()=>{
    Object.defineProperty(window.visualViewport,"height",{configurable:true,value:490});
    window.visualViewport!.dispatchEvent(new Event("resize"));
  });
  await page.waitForTimeout(300);
  const bounds=await save.boundingBox();
  await page.screenshot({path:"../../.appdata/qa/unified/calendar-"+(edit?"edit":"new")+"-"+info.project.name+".png",...(mobile?{clip:{x:0,y:0,width:390,height:490}}:{})});
  if(mobile) {
    expect(bounds!.y+bounds!.height).toBeLessThanOrEqual(490);
    const field=await notes.boundingBox(), footer=await drawer.locator(".dialog-footer").boundingBox();
    expect(field!.y+field!.height).toBeLessThanOrEqual(footer!.y+1);
    await page.evaluate(()=>{
      Object.defineProperty(window.visualViewport,"height",{configurable:true,value:844});
      window.visualViewport!.dispatchEvent(new Event("resize"));
    });
    await expect.poll(async()=> (await save.boundingBox())!.y).toBeGreaterThan(490);
  }
  if(mobile) await save.tap(); else await save.press("Enter");
  await expect(drawer).toBeHidden();
  expect(writes).toHaveLength(2);
  expect(writes[0].key).toBeTruthy();
  if(edit) expect(writes[0].key).toBe(stamp);
  expect(writes[1]).toEqual(writes[0]);
});
