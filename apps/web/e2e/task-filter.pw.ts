import {expect,test} from "@playwright/test";
import {prepare} from "./empty-account";

test.use({reducedMotion:"reduce",deviceScaleFactor:0.5});
for(const width of [1440,1920,2560]) test("task filters "+width,async({page,isMobile})=>{
  test.skip(isMobile);
  await page.setViewportSize({width,height:1080});
  const writes=await prepare(page,false,false);
  const stamp="2026-12-28T01:00:00Z";
  const items=["核对资料","提交报告","联系同事","归档文稿"].map((title,i)=>({
    id:"task-"+i,userId:"owner",title,description:"",priority:"P1",cognitiveLoad:"low",durationMinutes:10,
    createdAt:stamp,updatedAt:stamp,goalId:null,completed:i===2,archived:i===3,completedAt:i===2?stamp:null,
    tags:i===0?["项目"]:["其他"],
  }));
  let fail=width===2560;
  await page.route("**/api/v1/microtasks?*",r=>fail?r.fulfill({status:503,json:{status:503,detail:"请求暂时失败"}}):r.fulfill({json:{items}}));
  await page.goto("/microtasks");
  const search=page.getByLabel("搜索微任务");
  if(fail){
    const retry=page.getByRole("button",{name:"重试加载微任务"});
    await expect(retry).toBeVisible();
    await expect(page.getByText(/还没有微任务|没有符合筛选/)).toHaveCount(0);
    fail=false;
    await retry.press("Enter");
  }
  await page.getByText("核对资料",{exact:true}).first().waitFor({timeout:5000});
  await search.fill("#项目");
  await expect(page.getByRole("button",{name:"查看微任务：提交报告"})).toHaveCount(0);
  await page.screenshot({path:"../../.appdata/qa/unified/tasks-"+width+"-"+(process.env.WIDE_STAGE??"after")+".png"});
  await expect(page.getByText("核对资料",{exact:true}).first()).toBeVisible({timeout:2000});
  await expect(page.getByText("联系同事",{exact:true})).toHaveCount(0);
  const open=page.getByRole("button",{name:"查看微任务：核对资料"});
  await open.press("Enter");
  const detail=page.getByRole("dialog",{name:"微任务详情"});
  await expect(detail).toBeVisible();
  await page.keyboard.press("Escape");
  await expect(detail).toBeHidden();
  await expect(open).toBeFocused({timeout:2000});
  await expect(search).toHaveValue("#项目");
  await page.getByRole("button",{name:"按优先级",exact:true}).press("Enter");
  await expect(open).toBeVisible();
  await expect(search).toHaveValue("#项目");
  await page.getByRole("button",{name:"清单",exact:true}).press("Enter");
  await expect(open).toBeVisible();
  await search.fill(" 联系同事 ");
  await expect(page.getByText("联系同事",{exact:true})).toBeVisible();
  await expect(page.getByText(/没有符合筛选/)).toHaveCount(0);
  await search.fill("归档文稿");
  await expect(page.getByText("归档文稿",{exact:true})).toBeVisible();
  await search.fill("没有匹配");
  await page.getByRole("button",{name:"清除全部筛选"}).press("Enter");
  await expect(search).toBeFocused();
  await expect(page.getByText("提交报告",{exact:true}).first()).toBeVisible();
  expect(writes).toEqual([]);
});
