import {expect,test} from "@playwright/test";
import {prepare} from "./empty-account";

test.describe("wide workbench",()=>{
  test.skip(({isMobile})=>isMobile,"Desktop only");
  test.use({reducedMotion:"reduce",deviceScaleFactor:0.5});
  for(const width of [1440,1920,2560])test("focus and energy at "+width,async({page})=>{
    await page.setViewportSize({width,height:1080});
    const writes=await prepare(page,true);
    await page.goto("/focus");
    await page.getByRole("button",{name:"以游客身份预览"}).click();
    await page.getByRole("status",{name:"游客预览，示例数据只读"}).waitFor();
    for(const path of ["focus","energy"]){
      if(path!=="focus")await page.locator('a[href="/'+path+'"]:visible').first().click();
      await page.locator({focus:".focus-control",energy:".energy-page .energy-source-pill"}[path]!).first().waitFor();
      await page.evaluate(()=>document.fonts.ready);
      await page.screenshot({animations:"disabled",path:"../../.appdata/qa/unified/wide-"+path+"-"+width+"-"+(process.env.WIDE_STAGE??"after")+".png"});
      const stage=page.locator(".energy-chart-stage").first();
      await stage.press("Home");
      await expect(page.locator(".energy-readout-hint")).toHaveCount(0);
      await stage.press("End");
      await stage.press("Escape");
      await expect(page.locator(".energy-readout-hint").first()).toBeVisible();
      if(path==="energy"){
        expect((await page.locator(".mood-timeline").boundingBox())!.y).toBeLessThan(1050);
      }
      expect.soft(await page.evaluate(()=>document.documentElement.scrollWidth)).toBeLessThanOrEqual(width);
    }
    expect(writes).toEqual([]);
  });
});
