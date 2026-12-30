import type {Page} from "@playwright/test";
import {emptyReviewSummary} from "../src/features/review/__fixtures__/summary";

export async function prepare(page:Page,guest:boolean,failFirstRefresh=true){
  const user={id:"owner",email:"owner@example.com",displayName:"测试",timezone:"Asia/Shanghai",themeMode:"light"};
  let refresh=0,login=0;
  const writes:string[]=[];
  await page.route("**/api/v1/**",route=>{
    const req=route.request(),url=new URL(req.url()),path=url.pathname;
    if(path.endsWith("/auth/refresh") && guest)return route.fulfill({status:401,json:{status:401}});
    if(path.endsWith("/auth/refresh") && failFirstRefresh && ++refresh===1 || path.endsWith("/auth/login") && ++login===1)
      return route.fulfill({json:{user,accessToken:""}});
    if(path.endsWith("/auth/login") || path.endsWith("/auth/refresh"))return route.fulfill({json:{user,accessToken:"fixture"}});
    if(req.method()!=="GET" && !path.includes("/auth/"))writes.push(path);
    const json=path.endsWith("/me")?user:path.endsWith("/workspaces")?{workspaces:[]}
      :path.endsWith("/review/summary")?emptyReviewSummary(url.searchParams.get("from")!,url.searchParams.get("to")!)
      :path.endsWith("/rescue/history")?{snapshots:[]}:path.endsWith("/energy/today")?{localDay:url.searchParams.get("day"),computedAt:new Date().toISOString(),score:75,timezone:user.timezone,tier:"steady",dataFreshness:"baseline_only",hourlyCurve:[],focusShields:[],drivers:{summary:"基线"},diagnostics:{baselineReadyDays:0}}:{items:[]};
    return route.fulfill({status:path.endsWith("/ws-ticket")?503:200,json});
  });
  return writes;
}
