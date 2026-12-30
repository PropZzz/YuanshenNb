import {expect,test} from "@playwright/test";
import {prepare} from "./empty-account";

test.use({reducedMotion:"reduce",deviceScaleFactor:0.5});
for(const width of [1440,1920,2560]) test("task transition "+width,async({page,isMobile})=>{
  test.skip(isMobile);
  await page.setViewportSize({width,height:1000});
  await prepare(page,false,false);
  const stamp="2026-12-28T01:00:00Z";
  const archived=width===1440;
  const task={id:"task-0",userId:"owner",title:"核对资料",description:"",priority:"P1",cognitiveLoad:"low",durationMinutes:10,
    createdAt:stamp,updatedAt:stamp,goalId:null,completed:archived,archived,completedAt:archived?stamp:null,tags:["项目"]};
  const patches:unknown[]=[];
  let offline=false;
  const fail={status:503,json:{status:503,detail:"请求暂时失败"}};
  await page.route("**/api/v1/microtasks?*",r=>offline?r.fulfill(fail):r.fulfill({json:{items:[task]}}));
  await page.route("**/api/v1/microtasks/task-0",async r=>{
    const patch=r.request().postDataJSON();
    patches.push(patch);
    if(width===2560 && patches.length===1) return r.fulfill(fail);
    Object.assign(task,patch,{completedAt:patch.completed?stamp:null});
    offline=width===1920;
    await r.fulfill({json:task});
  });
  await page.goto("/microtasks");
  const search=page.getByLabel("搜索微任务");
  await search.fill("核对");
  await page.getByRole("button",{name:"查看微任务：核对资料"}).press("Enter");
  const dialog=page.getByRole("dialog",{name:"微任务详情"});
  const action=dialog.getByRole("button",{name:archived?"恢复待处理":"标记完成"});
  await action.press("Enter");
  if(width===2560){
    await expect(dialog.getByRole("alert")).toBeVisible({timeout:2500});
    await action.press("Enter");
  }
  await expect.poll(()=>patches.length).toBe(width===2560?2:1);
  if(archived) await page.keyboard.press("Escape");
  if(width===1920) await expect(dialog.getByRole("alert")).toContainText("列表刷新失败");
  await page.screenshot({path:"../../.appdata/qa/unified/transition-"+width+"-"+(process.env.WIDE_STAGE??"after")+".png"});
  if(archived) await expect(page.getByRole("button",{name:"完成微任务：核对资料"})).toBeVisible({timeout:2000});
  else await expect(dialog.getByRole("button",{name:"恢复待处理"})).toBeVisible({timeout:2000});
  if(width===1920){
    offline=false;
    await dialog.getByRole("button",{name:"重试刷新"}).press("Enter");
    await expect(dialog.getByRole("alert")).toHaveCount(0);
    await expect(dialog.getByRole("button",{name:"恢复待处理"})).toBeVisible();
    expect(patches).toEqual([{completed:true,expectedUpdatedAt:stamp}]);
  }
  if(archived) expect(patches).toEqual([{completed:false,archived:false,expectedUpdatedAt:stamp}]);
  await expect(search).toHaveValue("核对");
});
