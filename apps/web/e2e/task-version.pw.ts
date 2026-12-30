import {expect,test} from "@playwright/test";
import {prepare} from "./empty-account";

test.use({reducedMotion:"reduce",deviceScaleFactor:0.5});
for(const width of [1440,1920,2560]) test("versioned task edit "+width,async({page,isMobile})=>{
  test.skip(isMobile);
  await page.setViewportSize({width,height:1000});
  await prepare(page,false,false);
  const stamp="2026-12-28T01:00:00Z";
  const task={id:"task-0",userId:"owner",title:"核对资料",description:"原备注",priority:"P1",cognitiveLoad:"low",durationMinutes:10,
    createdAt:stamp,updatedAt:stamp,goalId:null,completed:false,archived:false,completedAt:null,tags:["项目"]};
  const versions:string[]=[];
  let fail=false;
  await page.route("**/api/v1/microtasks?*",r=>fail?r.fulfill({status:503,json:{status:503}}):r.fulfill({json:{items:[task]}}));
  await page.route("**/api/v1/microtasks/task-0",async r=>{
    const patch=r.request().postDataJSON();
    versions.push(patch.expectedUpdatedAt);
    if(versions.length===1 || (width===2560 && versions.length===2)){
      task.title="云端标题";
      task.description="云端备注"+versions.length;
      task.updatedAt="2026-12-28T01:00:0"+versions.length+"Z";
      fail=width===1920;
      return r.fulfill({status:409,json:{status:409,code:"conflict",detail:"microtask has changed"}});
    }
    Object.assign(task,patch);
    await r.fulfill({json:task});
  });
  await page.goto("/microtasks");
  await page.getByRole("button",{name:"查看微任务：核对资料"}).press("Enter");
  const drawer=page.getByRole("dialog",{name:"微任务详情"});
  await drawer.getByRole("button",{name:"编辑",exact:true}).press("Enter");
  const title=drawer.getByLabel("任务标题");
  await title.fill("本机草稿");
  await drawer.getByRole("button",{name:"保存修改"}).press("Enter");
  for(let i=1;i<=(width===2560?2:1);i++){
    if(width===1920){
      const retry=drawer.getByRole("button",{name:"重新获取云端任务"});
      await expect(retry).toBeVisible();
      fail=false;
      await retry.press("Enter");
    }
    await expect(drawer.getByText("备注 · 云端备注"+i)).toBeVisible();
    await expect(drawer.getByText("标题 · 云端标题")).toHaveCount(i===1?1:0);
    await expect(title).toHaveValue("本机草稿");
    await expect(drawer.getByRole("button",{name:/保存修改/})).toBeDisabled();
    await page.screenshot({path:"../../.appdata/qa/unified/version-"+width+".png"});
    await drawer.getByRole("button",{name:"合并并核对"}).press("Enter");
    await expect(title).toHaveValue("本机草稿");
    await expect(drawer.getByLabel(/备注/)).toHaveValue("云端备注"+i);
    expect(versions).toHaveLength(i);
    await drawer.getByRole("button",{name:"确认保存修改"}).press("Enter");
  }
  await expect(drawer.getByRole("heading",{name:"本机草稿"})).toBeVisible();
  expect(versions).toEqual([stamp,"2026-12-28T01:00:01Z",...(width===2560?["2026-12-28T01:00:02Z"]:[])]);
});
