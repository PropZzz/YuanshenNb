import { expect, test } from "@playwright/test";
import { emptyReviewSummary } from "../src/features/review/__fixtures__/summary";

test("goal draft survives a conflicting save and merges remote progress", async ({page},info) => {
  const user = {id:"goal-demo",displayName:"测试",email:"goal@example.com",timezone:"Asia/Shanghai",themeMode:"light"};
  const v1="2026-12-04T12:00:00.123456Z", v2="2026-12-04T13:00:00.123456Z";
  let goal={id:"one",userId:user.id,title:"阅读",description:"",priority:"P1",deadline:null,
    steps:[{id:"one",title:"整理资料",completed:false}],createdAt:v1,updatedAt:v1};
  const writes:typeof goal[]=[];
  const versions:string[]=[];
  await page.route("**/api/v1/**",route=>{
    const url=new URL(route.request().url()), path=url.pathname;
    if(path.endsWith("/goals/one") && route.request().method()==="PATCH"){
      const body=route.request().postDataJSON();
      writes.push(body);
      versions.push(body.expectedUpdatedAt);
      if(writes.length===1){
        goal={...goal,updatedAt:v2,steps:[{id:"one",title:"整理资料",completed:true},{id:"two",title:"总结要点",completed:false}]};
        return route.fulfill({status:409,json:{type:"about:blank",title:"Conflict",status:409,code:"CONFLICT",detail:"goal changed"}});
      }
      goal={...goal,title:body.title,steps:body.steps};
      return route.fulfill({json:goal});
    }
    const json=path.endsWith("/refresh") ? {user,accessToken:"fixture"} : path.endsWith("/me") ? user
      : path.endsWith("/review/summary") ? emptyReviewSummary(url.searchParams.get("from")!,url.searchParams.get("to")!)
      : path.endsWith("/goals") ? {items:[goal]} : path.endsWith("/workspaces") ? {workspaces:[]}
      : path.endsWith("/energy/today") ? {score:75,hourlyCurve:[],focusShields:[]} : {items:[]};
    return route.fulfill({status:path.endsWith("/ws-ticket")?503:200,json});
  });
  await page.goto("/goals?goal=one");
  const drawer=page.getByRole("dialog");
  const title=drawer.getByLabel("目标名称");
  await title.fill("阅读与总结");
  const save=drawer.getByRole("button",{name:"保存目标"});
  await save.click();
  const load=drawer.getByRole("button",{name:"载入云端版本"});
  await expect(load).toBeVisible();
  await expect(save).toBeDisabled();
  await load.scrollIntoViewIfNeeded();
  await page.screenshot({path:"../../.appdata/qa/unified/goal-version-"+info.project.name+".png"});
  if(info.project.name==="mobile") await load.tap();
  else { await load.focus(); await load.press("Enter"); }
  await expect(title).toHaveValue("阅读与总结");
  await save.click();
  await expect(drawer).toBeHidden();
  expect(versions).toEqual([v1,v2]);
  expect(writes[1].steps.map(step=>step.completed)).toEqual([true,false]);
});

test("new goal survives a failed save and tab refresh", async ({page},info) => {
  const user={id:"draft-demo",displayName:"测试",email:"draft@example.com",timezone:"Asia/Shanghai",themeMode:"light"};
  let attempts=0;
  const writes: { key:string; body:unknown }[]=[];
  await page.route("**/api/v1/**",route=>{
    const req=route.request(), url=new URL(req.url()), path=url.pathname;
    if(path.endsWith("/goals") && req.method()==="POST"){
      writes.push({key:req.headers()["idempotency-key"],body:req.postDataJSON()});
      if(++attempts===1) return route.fulfill({status:503,json:{type:"about:blank",title:"Service Unavailable",status:503,code:"SERVICE_UNAVAILABLE",detail:"服务暂时不可用"}});
      const now=new Date().toISOString();
      return route.fulfill({status:201,json:{id:"new",userId:user.id,createdAt:now,updatedAt:now,deadline:null,...req.postDataJSON()}});
    }
    const json=path.endsWith("/refresh") ? {user,accessToken:"fixture"} : path.endsWith("/me") ? user
      : path.endsWith("/review/summary") ? emptyReviewSummary(url.searchParams.get("from")!,url.searchParams.get("to")!)
      : path.endsWith("/workspaces") ? {workspaces:[]} : path.endsWith("/energy/today") ? {score:75,hourlyCurve:[],focusShields:[]} : {items:[]};
    return route.fulfill({status:path.endsWith("/ws-ticket")?503:200,json});
  });
  await page.goto("/goals?panel=new");
  const dialog=page.getByRole("dialog"), title=dialog.getByLabel("目标名称"), save=dialog.getByRole("button",{name:"保存目标"});
  await title.fill("整理阅读笔记");
  await dialog.getByLabel("执行步骤（每行一项）").fill("归纳要点");
  await save.click();
  await expect(dialog.getByRole("alert")).toBeVisible();
  await page.reload();
  await expect(title).toHaveValue("整理阅读笔记");
  await expect(dialog.getByLabel("执行步骤（每行一项）")).toHaveValue("归纳要点");
  expect(attempts).toBe(1);
  await expect(dialog.getByText(/已恢复草稿/)).toBeVisible();
  await expect(save).toBeVisible();
  await dialog.evaluate(async el => {
    await Promise.all(el.getAnimations({subtree:true}).filter(a=>a.effect?.getTiming().iterations!==Infinity).map(a=>a.finished.catch(()=>{})));
  });
  await expect(save).toBeInViewport({ratio:0.99,timeout:1500});
  await page.screenshot({path:"../../.appdata/qa/unified/goal-draft-"+info.project.name+".png"});
  await save.click();
  await expect(dialog).toBeHidden();
  expect(attempts).toBe(2);
  expect(writes[0].key).toBeTruthy();
  expect(writes[1]).toEqual(writes[0]);
  expect(await page.evaluate(()=>sessionStorage.getItem("shixu:goal-draft:v1"))).toBeNull();
});
