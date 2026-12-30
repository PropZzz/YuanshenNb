import {expect,test} from "@playwright/test";
import {prepare} from "./empty-account";

test("guest goal sign-in, escape and failed login preserve only the draft",async({page},info)=>{
  const writes=await prepare(page,true);
  await page.goto("/goals?panel=new");
  const button=(name:string)=>page.getByRole("button",{name,exact:true});
  await button("以游客身份预览").click();
  const title=page.getByLabel("目标名称");
  await title.fill("准备读书分享");
  await page.getByLabel("执行步骤（每行一项）").fill("整理笔记");
  await button("登录后保存").click();
  const dialog=page.getByRole("dialog",{name:"登录正式账号"});
  await expect(dialog).toBeVisible();
  await page.keyboard.press("Escape");
  await expect(dialog).toBeHidden();
  await expect(title).toHaveValue("准备读书分享");
  if(info.project.name==="mobile")await button("登录后保存").tap();
  else await button("登录后保存").press("Enter");
  await dialog.getByLabel("邮箱地址").fill("owner@example.com");
  await dialog.getByLabel("密码",{exact:true}).fill("Synthetic-Only-1");
  await button("登录并进入工作台").click();
  await expect(dialog.getByText("登录信息不完整，请重新登录。")).toBeVisible();
  await button("登录并进入工作台").click();
  await expect(page.getByText(/已恢复预览时填写的目标/)).toBeVisible();
  await expect(title).toHaveValue("准备读书分享");
  await expect(page.getByLabel("执行步骤（每行一项）")).toHaveValue("整理笔记");
  await expect(button("保存目标")).toBeInViewport({ratio:0.99});
  await page.screenshot({animations:"disabled",path:"../../.appdata/qa/unified/guest-goal-"+info.project.name+".png"});
  await page.keyboard.press("Escape");
  await expect(page).toHaveURL(/\/goals$/);
  await expect(title).toBeHidden();
  expect(writes).toEqual([]);
});

test("returning user retries bootstrap on the original route",async({page},info)=>{
  const writes=await prepare(page,false);
  await page.goto("/focus");
  await expect(page.getByText(/登录信息不完整/)).toBeVisible();
  await page.getByRole("button",{name:"重新加载"}).click();
  await expect(page.getByRole("link",{name:/去安排第一段专注/})).toBeVisible();
  await expect(page.getByRole("heading",{name:"今天还没有安排"})).toBeVisible();
  await expect(page.getByText("0 / 0 已完成")).toHaveCount(0);
  await page.screenshot({animations:"disabled",path:"../../.appdata/qa/unified/empty-focus-"+info.project.name+".png"});
  await page.getByRole("link",{name:/去安排第一段专注/}).click();
  await expect(page.getByRole("dialog",{name:"新增日程"})).toBeVisible();
  expect(writes).toEqual([]);
});

test("empty account shortcuts lead to goals and energy without writing",async({page},info)=>{
  const writes=await prepare(page,false);
  await page.goto("/focus");
  await page.getByRole("button",{name:"重新加载"}).click();
  const links=page.getByRole("navigation",{name:"常用入口"});
  for(const [name,path] of [["我的目标","/goals"],["精力与心情","/energy"],["查看完整日历","/calendar"]]){
    const link=links.getByRole("link",{name:new RegExp(name)});
    await expect(link).toBeVisible();
    if(info.project.name==="mobile")await link.tap();
    else await link.press("Enter");
    await expect(page).toHaveURL(new RegExp(path));
    if(path==="/goals"){
      await page.getByRole("button",{name:"创建第一个目标"}).click();
      await expect(page.getByLabel("目标名称")).toBeVisible();
      await page.keyboard.press("Escape");
      await expect(page.getByLabel("目标名称")).toBeHidden();
    }
    if(path==="/energy")await expect(page.getByLabel("添加状态笔记")).toBeVisible();
    await page.goBack();
  }
  expect(writes).toEqual([]);
});
