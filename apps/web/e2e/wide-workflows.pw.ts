import {expect,test} from "@playwright/test";
import {prepare} from "./empty-account";

test.describe("wide workbench",()=>{
  test.skip(({isMobile})=>isMobile,"Desktop only");
  test.use({reducedMotion:"reduce",deviceScaleFactor:0.5});
  for(const width of [1440,1920,2560])test("calendar goals and review at "+width,async({page})=>{
    await page.setViewportSize({width,height:1080});
    const writes=await prepare(page,true);
    await page.goto("/calendar");
    await page.getByRole("button",{name:"以游客身份预览"}).click();
    await page.getByRole("status",{name:"游客预览，示例数据只读"}).waitFor();
    for(const path of ["calendar","goals","review"]){
      if(path!=="calendar")await page.locator('a[href="/'+path+'"]:visible').first().click();
      await page.locator({calendar:".calendar-toolbar",goals:".legacy-goal-card",review:".review-energy-trend"}[path]!).first().waitFor();
      await page.evaluate(()=>document.fonts.ready);
      await page.screenshot({animations:"disabled",path:"../../.appdata/qa/unified/wide-"+path+"-"+width+"-"+(process.env.WIDE_STAGE??"after")+".png"});
      if(path==="calendar"){
        const toolbar=page.locator(".calendar-toolbar");
        expect((await toolbar.boundingBox())!.height).toBeLessThan(110);
        const month=toolbar.getByRole("button",{name:"月视图"});
        await month.press("Enter");
        await expect(month).toHaveAttribute("aria-pressed","true");
        await toolbar.getByRole("button",{name:"周视图"}).press("Space");
        const more=toolbar.locator(".calendar-tools-toggle");
        if(await more.isVisible())await more.press("Enter");
        const filter=toolbar.getByRole("button",{name:"筛选",exact:true});
        await filter.press("Enter");
        await expect(page.locator(".calendar-filter-content")).toBeVisible();
        await page.keyboard.press("Escape");
        await expect(filter).toBeFocused();
      }else if(path==="goals"){
        const box=(await page.locator(".legacy-goals").boundingBox())!;
        const top=(await page.locator(".guest-preview-banner").boundingBox())!;
        expect(Math.abs(box.x+box.width/2-top.x-top.width/2)).toBeLessThan(2);
        const detail=page.getByRole("button",{name:/目标详情/}).first();
        await detail.press("Enter");
        await expect(page.getByRole("dialog",{name:"目标详情"})).toBeVisible();
        await page.keyboard.press("Escape");
        await expect(detail).toBeFocused();
      }else{
        const chart=page.locator(".legacy-review .review-energy-trend");
        const workload=page.locator(".legacy-workload");
        expect((await chart.boundingBox())!.y).toBe((await workload.boundingBox())!.y);
        await chart.locator("summary").first().press("Enter");
        await expect(chart.locator("table").first()).toBeVisible();
      }
      expect.soft(await page.evaluate(()=>document.documentElement.scrollWidth)).toBeLessThanOrEqual(width);
    }
    expect(writes).toEqual([]);
  });
});
