import { expect, test, type Page } from '@playwright/test';
import type { components } from '../src/api/schema';
import { mkdir } from 'node:fs/promises';
import path from 'node:path';
import { emptyReviewSummary } from '../src/features/review/__fixtures__/summary';

async function expectCalendarReady(page: import('@playwright/test').Page) {
 const toolbar = page.getByRole('region', { name: '日历控制栏' });
 if ((page.viewportSize()?.width ?? 0) <= 600) {
  const view = toolbar.getByRole('combobox', {name:'切换日历视图'});
  await expect(view).toBeVisible();
  await expect(view).toHaveText('日视图');
  await expect(toolbar).toHaveAttribute('data-view','day');
 } else {
  await expect(toolbar.getByRole('button', {name:'月视图', exact:true})).toBeVisible();
 }
}

// Isolated motion fixtures: no production data and no successful write responses.
const user={id:'motion-fixture',email:'motion@example.com',displayName:'动效验收',timezone:'Asia/Shanghai',themeMode:'light',createdAt:'2026-11-23T00:00:00Z',updatedAt:'2026-11-23T00:00:00Z'};
async function prepare(page:Page){
 const writes:string[]=[],errors:string[]=[];
 page.on('pageerror',error=>errors.push(error.message));
 await page.route('**/api/v1/**',async route=>{
  const req=route.request(),url=new URL(req.url());
  if(req.method()!=='GET'&&!url.pathname.includes('/auth/')){writes.push(url.pathname);await route.fulfill({status:503,json:{detail:'Motion fixtures never persist data'}});return;}
  let body:unknown={};
  if(url.pathname.endsWith('/auth/refresh'))body={accessToken:'motion-fixture',user};
  else if(url.pathname.endsWith('/auth/ws-ticket')){await route.fulfill({status:503,json:{detail:'No realtime connection in motion fixtures'}});return;}
  else if(url.pathname.endsWith('/auth/me'))body=user;
  else if(url.pathname.endsWith('/auth/preferences'))body={userId:user.id,defaultFocusMinutes:25,shortBreakMinutes:5,longBreakMinutes:15,longBreakInterval:4,autoStartNextFocus:false,quietDuringFocus:false,browserNotificationsEnabled:false,updatedAt:null} satisfies components['schemas']['UserPreferencesDTO'];
  else if(url.pathname.endsWith('/health'))body={ok:true,dbStatus:'up'};
  else if(url.pathname.endsWith('/schedule/items'))body={items:[]};
  else if(['/api/v1/goals','/api/v1/microtasks','/api/v1/mood/entries'].includes(url.pathname))body={items:[]};
  else if(url.pathname.endsWith('/rescue/history'))body={snapshots:[]};
  else if(url.pathname.endsWith('/energy/today'))body={localDay:url.searchParams.get('day')!,timezone:user.timezone,computedAt:'2026-12-01T01:00:00Z',score:70,tier:'steady',dataFreshness:'baseline_only',hourlyCurve:[],focusShields:[],drivers:{sleepRecoveryScore:30,autonomicDeltaScore:0,circadianScore:40,cognitiveLoadDrainScore:0,recoveryBufferBonusScore:0,summary:'动效验收的基线样本'},diagnostics:{baselineReadyDays:0}} satisfies components['schemas']['EnergyTodayResponse'];
  else if(url.pathname.endsWith('/energy/profile'))body={userId:user.id,chronotype:'balanced',workStartMinute:540,workEndMinute:1080,minRecoveryBufferMin:15,preferredFocusWindows:[],updatedAt:user.updatedAt} satisfies components['schemas']['EnergyProfileDTO'];
  else if(url.pathname.endsWith('/review/summary'))body=emptyReviewSummary(url.searchParams.get('from')!,url.searchParams.get('to')!);
  else if(url.pathname.endsWith('/workspaces'))body={workspaces:[]};
  await route.fulfill({json:body});
 });
 return {writes,errors};
}

async function maxPixelDifference(page:Page,before:Buffer,after:Buffer){
 return page.evaluate(async({before,after})=>{
  const pixels=async(bytes:number[])=>{
   const bitmap=await createImageBitmap(new Blob([new Uint8Array(bytes)],{type:'image/png'}));
   const canvas=new OffscreenCanvas(bitmap.width,bitmap.height),context=canvas.getContext('2d')!;
   context.drawImage(bitmap,0,0);bitmap.close();
   return context.getImageData(0,0,canvas.width,canvas.height).data;
  };
  const [a,b]=await Promise.all([pixels(before),pixels(after)]);
  if(a.length!==b.length)return Infinity;
  return a.reduce((max,channel,index)=>Math.max(max,Math.abs(channel-b[index])),0);
 },{before:[...before],after:[...after]});
}

test('navigation selection stays behind the content and follows the collapsed rail', async ({ page }, info) => {
 const { writes, errors } = await prepare(page);
 await page.goto('/calendar');
 const nav = page.getByRole('navigation', { name: info.project.name === 'desktop' ? '主导航' : '移动端导航' });
 const selected = nav.getByRole('link', { name: '智能日历', exact: true });
 const indicator = selected.locator('.nav-active-indicator,.mobile-nav-indicator');
 await expect(selected).toHaveAttribute('aria-current', 'page');
 await expect(indicator).toHaveCSS('position', 'absolute');
 await expect(indicator).toHaveAttribute('aria-hidden', 'true');
 const assertBounds = async () => {
  const link = (await selected.boundingBox())!, plate = (await indicator.boundingBox())!;
  expect(plate.width).toBeGreaterThan(link.width * .7);
  expect(plate.height).toBeGreaterThan(link.height * .6);
  expect(plate.x).toBeGreaterThanOrEqual(link.x - 1);
  expect(plate.y).toBeGreaterThanOrEqual(link.y - 1);
  expect(plate.x + plate.width).toBeLessThanOrEqual(link.x + link.width + 1);
  expect(plate.y + plate.height).toBeLessThanOrEqual(link.y + link.height + 1);
 };
 await assertBounds();
 await expectCalendarReady(page);
 await page.evaluate(() => document.fonts.ready);
 const output = path.resolve('.impeccable/review/navigation-motion');
 await mkdir(output, { recursive: true });
 for (const theme of ['light', 'dark']) {
  await page.evaluate(dark => document.documentElement.classList.toggle('dark', dark), theme === 'dark');
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(true);
  await page.screenshot({ path: path.join(output, `${info.project.name}-${theme}.png`) });
 }
 await page.evaluate(() => document.documentElement.classList.remove('dark'));
 if (info.project.name === 'desktop') {
  const icon = selected.locator('.ui-icon');
  const before = (await icon.boundingBox())!;
  await page.getByRole('button', { name: '折叠侧栏', exact: true }).click();
  await expect(page.locator('.workbench-shell')).toHaveClass(/sidebar-collapsed/);
  await expect(async () => { await assertBounds(); }).toPass();
  const link = (await selected.boundingBox())!, glyph = (await icon.boundingBox())!;
  expect(Math.abs(glyph.x + glyph.width / 2 - link.x - link.width / 2)).toBeLessThan(1);
  expect(glyph.width).toBe(before.width);
 }
 await nav.getByRole('link', { name: '专注', exact: true }).click();
 await expect(nav.locator('[aria-current="page"]')).toHaveCount(1);
 await expect(nav.locator('[aria-current="page"]')).toHaveAttribute('href', '/focus');
 expect(writes).toEqual([]); expect(errors).toEqual([]);
});

test('secondary pages keep their owning navigation item selected', async ({ page }, info) => {
 const { writes, errors } = await prepare(page);
 const nav = page.getByRole('navigation', { name: info.project.name === 'desktop' ? '主导航' : '移动端导航' });
 for (const [route, parent] of [['/energy', '/energy'], ['/microtasks', info.project.name === 'desktop' ? '/microtasks' : '/profile'], ['/settings', '/profile'], ['/bluetooth', info.project.name === 'desktop' ? '/diagnostics' : '/profile'], ['/integrations', '/calendar']]) {
  await page.goto(route);
  await expect(nav.locator('[aria-current="page"]')).toHaveCount(1);
  await expect(nav.locator('[aria-current="page"]')).toHaveAttribute('href', parent);
 }
 expect(writes).toEqual([]); expect(errors).toEqual([]);
});

test('command actions return keyboard focus after animated and reduced-motion dialogs', async ({ page }) => {
 const { writes, errors } = await prepare(page);
 for (const reducedMotion of ['no-preference', 'reduce'] as const) {
  await page.emulateMedia({ reducedMotion }); await page.goto('/calendar');
  const origin = page.locator('#main-content');
 for (const [command, title] of [['打开偏好设置', '偏好设置'], ['查看快捷键速查', '快捷键速查'], ['切换账户', '切换账户']]) {
   await origin.focus(); await page.keyboard.press('Control+k');
   const commands = page.getByRole('dialog', { name: '全局命令' });
   await commands.getByLabel('搜索命令').fill(command); await page.keyboard.press('Enter');
   await expect(commands).toHaveCount(0);
   const dialog = page.getByRole('dialog', { name: title, exact: true });
   await expect(dialog).toHaveAttribute('data-motion-state', 'open');
   await page.keyboard.press('Escape'); await expect(dialog).toHaveCount(0);
   await expect(origin).toBeFocused();
  }
 }
 expect(writes).toEqual([]); expect(errors).toEqual([]);
});

test('account switching keeps the scrolled workspace and fixed navigation stationary', async ({ page }, info) => {
 const { writes, errors } = await prepare(page);
 const output = path.resolve('.impeccable/review/web-motion'); await mkdir(output, { recursive: true });
 for (const theme of ['light', 'dark']) {
  await page.goto('/calendar');
  await expect(page.locator('.time-map-body')).toBeVisible();
  await page.evaluate(() => document.fonts.ready);
  await page.evaluate(dark => { document.documentElement.classList.toggle('dark', dark); scrollTo(0, document.documentElement.scrollHeight); }, theme === 'dark');
  const nav = page.locator(info.project.name === 'desktop' ? '.workbench-sidebar' : '.mobile-navigation');
  const before = (await nav.boundingBox())!;
  const scrollBefore = await page.evaluate(() => scrollY);
  if (info.project.name === 'desktop') await page.getByRole('button', { name: '切换账户', exact: true }).click();
  else {
   await page.locator('#main-content').focus(); await page.keyboard.press('Control+k');
   await page.getByLabel('搜索命令').fill('切换账户'); await page.keyboard.press('Enter');
  }
  const dialog = page.getByRole('dialog', { name: '切换账户', exact: true });
  await expect(dialog).toBeVisible();
  await expect(page.locator('.workbench-shell')).toHaveAttribute('inert', '');
  const samples = await page.evaluate(async selector => {
   const result: { transform: string; top: number; left: number; scroll: number }[] = [];
   const shell = document.querySelector('.workbench-shell')!, nav = document.querySelector(selector)!;
   await new Promise<void>(resolve => {
    const start = performance.now();
    const sample = () => {
     const bounds = nav.getBoundingClientRect();
     result.push({ transform: getComputedStyle(shell).transform, top: bounds.top, left: bounds.left, scroll: scrollY });
     if (performance.now() - start < 400) requestAnimationFrame(sample); else resolve();
    }; requestAnimationFrame(sample);
   }); return result;
  }, info.project.name === 'desktop' ? '.workbench-sidebar' : '.mobile-navigation');
  for (const sample of samples) {
   expect(sample.transform).toBe('none');
   expect(Math.abs(sample.top - before.y)).toBeLessThanOrEqual(1);
   expect(Math.abs(sample.left - before.x)).toBeLessThanOrEqual(1);
   expect(sample.scroll).toBe(scrollBefore);
  }
  await expect(dialog).toHaveAttribute('data-motion-state', 'open');
  await page.screenshot({ path: path.join(output, `${info.project.name}-account-${theme}.png`) });
  await page.keyboard.press('Escape'); await expect(dialog).toHaveCount(0);
  await expect(page.locator('.workbench-shell')).not.toHaveAttribute('inert');
  expect(await page.evaluate(() => scrollY)).toBe(scrollBefore);
 }
 expect(writes).toEqual([]); expect(errors).toEqual([]);
});

test('mobile drawer follows the pointer, settles, cancels and dismisses from its current position',async({page},info)=>{
 test.skip(info.project.name!=='mobile','Bottom-sheet gesture coverage');
 const {writes,errors}=await prepare(page);await page.goto('/calendar');
 const trigger=page.getByRole('button',{name:'设置',exact:true});await trigger.click();
 const drawer=page.getByRole('dialog',{name:'偏好设置'}),handle=drawer.locator('.drawer-grab-zone');
 await expect(drawer).toHaveAttribute('data-motion-state','open');
 const top=(await drawer.boundingBox())!.y,box=(await handle.boundingBox())!;
 await page.mouse.move(box.x+box.width/2,box.y+12);await page.mouse.down();
 await page.mouse.move(box.x+box.width/2,box.y+60,{steps:6});
 expect((await drawer.boundingBox())!.y-top).toBeGreaterThan(35);
 await expect(drawer).toHaveAttribute('data-motion-state','dragging');
 await page.waitForTimeout(140);await page.mouse.up();
 await expect(drawer).toHaveAttribute('data-motion-state','open');
 expect(Math.abs((await drawer.boundingBox())!.y-top)).toBeLessThan(1);
 // A stationary hold is not a flick, and pointer cancellation always settles.
 await handle.dispatchEvent('pointerdown',{pointerId:9,button:0,isPrimary:true,clientY:box.y+12});
 await handle.dispatchEvent('pointermove',{pointerId:9,clientY:box.y+100});
 await handle.dispatchEvent('pointercancel',{pointerId:9});
 await expect(drawer).toHaveAttribute('data-motion-state','open');
 expect(Math.abs((await drawer.boundingBox())!.y-top)).toBeLessThan(1);
 // Responsive edge changes cancel an active gesture instead of reusing its Y offset.
 await page.mouse.move(box.x+box.width/2,box.y+12);await page.mouse.down();
 await page.mouse.move(box.x+box.width/2,box.y+72,{steps:3});
 await page.setViewportSize({width:900,height:844});
 await expect(drawer).toHaveAttribute('data-motion-state','open');
 const desktopBounds=(await drawer.boundingBox())!;
 expect(desktopBounds.y).toBe(16);expect(desktopBounds.x+desktopBounds.width).toBe(884);
 await page.mouse.up();await page.setViewportSize({width:390,height:844});
 await expect(drawer).toHaveAttribute('data-motion-state','open');
 const finalBox=(await handle.boundingBox())!;
 await page.mouse.move(finalBox.x+finalBox.width/2,finalBox.y+12);await page.mouse.down();
 await page.mouse.move(finalBox.x+finalBox.width/2,finalBox.y+240,{steps:8});await page.mouse.up();
 await expect(drawer).toHaveCount(0);await expect(trigger).toBeFocused();
 expect(await page.locator('body').getAttribute('data-scroll-locked')).toBeNull();
 expect(writes).toEqual([]);expect(errors).toEqual([]);
});

test('page changes animate only content and query-only drawers leave the page still',async({page},info)=>{
 const {writes,errors}=await prepare(page);await page.goto('/calendar');
 await expectCalendarReady(page);
 expect(await page.locator('.route-surface').evaluate(el=>el.getAnimations().length)).toBe(0);
 expect(await page.locator('.route-surface').evaluate(el=>getComputedStyle(el).viewTransitionName)).toBe('none');
 const nav=page.getByRole('navigation',{name:info.project.name==='desktop'?'主导航':'移动端导航'});
 await nav.getByRole('link',{name:'我的',exact:true}).click();await expect(page).toHaveURL(/\/profile$/);
 await expect(page.locator('.route-surface')).toHaveAttribute('data-motion-state','open');
 await page.goBack();await expect(page).toHaveURL(/\/calendar$/);
 await expect(page.locator('.route-surface')).toHaveAttribute('data-motion-state','open');
 await page.getByRole('button',{name:'设置',exact:true}).click();
 await expect(page.getByRole('dialog')).toHaveAttribute('data-motion-state','open');
 expect(await page.locator('.route-surface').evaluate(el=>el.getAnimations().length)).toBe(0);
 await page.keyboard.press('Escape');await expect(page.getByRole('dialog')).toHaveCount(0);
 await page.emulateMedia({reducedMotion:'reduce'});await nav.getByRole('link',{name:'我的',exact:true}).click();
 await expect(page).toHaveURL(/\/profile$/);await expect(page.locator('.route-surface')).toHaveAttribute('data-motion-state','open');
 expect(await page.locator('.route-surface').evaluate(el=>el.getAnimations().filter(a=>Number(a.effect?.getTiming().duration)>1).length)).toBe(0);
 expect(writes).toEqual([]);expect(errors).toEqual([]);
});

test('rapid navigation keeps the latest destination and fallback handles browser history',async({page},info)=>{
 await page.emulateMedia({reducedMotion:'no-preference'});
 const {writes,errors}=await prepare(page);await page.goto('/calendar');
 const selector=info.project.name==='desktop'?'.sidebar-navigation':'.mobile-navigation';
 await expectCalendarReady(page);
 await page.evaluate(selector=>{
  const link=(to:string)=>(document.querySelector(`${selector} a[href="${to}"]`) as HTMLAnchorElement).click();
  link('/profile');link('/energy');link('/profile');
 },selector);
 await expect(page).toHaveURL(/\/profile$/);await expect(page.locator('.route-surface')).toHaveAttribute('data-motion-state','open');
 await page.evaluate(selector=>{
  (document.querySelector(`${selector} a[href="/calendar"]`) as HTMLAnchorElement).click();
  (document.querySelector(`${selector} a[href="/profile"]`) as HTMLAnchorElement).click();
 },selector);
 await page.waitForTimeout(450); // The deferred snapshot must not replay the cancelled destination.
 await expect(page).toHaveURL(/\/profile$/);
 // Exercise the non-native implementation in an independent document.
 await page.addInitScript(()=>{
  Object.defineProperty(document,'startViewTransition',{value:undefined,configurable:true});
  const animate=Element.prototype.animate;
  (window as unknown as {motionStarts:number}).motionStarts=0;
  Element.prototype.animate=function(...args:Parameters<typeof animate>){
   if(this.classList.contains('route-surface'))(window as unknown as {motionStarts:number}).motionStarts++;
   return animate.apply(this,args);
  };
 });
 await page.goto('/calendar');
 await expectCalendarReady(page);
 await page.locator(selector).getByRole('link',{name:'我的',exact:true}).click();
 await expect(page).toHaveURL(/\/profile$/);
 await expect(page.locator(selector).getByRole('link',{name:'我的',exact:true})).toHaveAttribute('aria-current','page');
 await expect(page.locator('.route-surface')).toHaveAttribute('data-motion-state','open');
 await page.goBack();await expect(page).toHaveURL(/\/calendar$/);
 await expect(page.locator(selector).getByRole('link',{name:'智能日历',exact:true})).toHaveAttribute('aria-current','page');
 await expect(page.locator('.route-surface')).toHaveAttribute('data-motion-state','open');
 expect(await page.evaluate(()=>(window as unknown as {motionStarts:number}).motionStarts)).toBeGreaterThanOrEqual(2);
 expect(await page.locator('.route-surface').evaluate(el=>getComputedStyle(el).willChange)).toBe('auto');
 expect(writes).toEqual([]);expect(errors).toEqual([]);
});

test('fallback navigation continues from its visible position when interrupted', async ({ page }, info) => {
 await page.emulateMedia({ reducedMotion: 'no-preference' });
 const { writes, errors } = await prepare(page);
 await page.addInitScript(() => {
  Object.defineProperty(document, 'startViewTransition', { value: undefined, configurable: true });
  const entries: { frames: Keyframe[]; animation: Animation }[] = [];
  (window as unknown as { routeEntries: typeof entries }).routeEntries = entries;
  const animate = Element.prototype.animate;
  Element.prototype.animate = function (...args: Parameters<typeof animate>) {
   const animation = animate.apply(this, args);
   if (this.classList.contains('route-surface')) {
    animation.pause(); entries.push({ frames: args[0] as Keyframe[], animation });
   }
   return animation;
  };
 });
 await page.goto('/calendar');
 const nav = page.getByRole('navigation', { name: info.project.name === 'desktop' ? '主导航' : '移动端导航' });
 await nav.getByRole('link', { name: '我的', exact: true }).click();
 await expect(nav.getByRole('link', { name: '我的', exact: true })).toHaveAttribute('aria-current', 'page');
 await expect(page.locator('.route-surface')).toHaveAttribute('data-motion-state', 'opening');
 await page.evaluate(() => {
  const entries = (window as unknown as { routeEntries: { animation: Animation }[] }).routeEntries;
  entries.at(-1)!.animation.currentTime = 60;
 });
 const pose = await page.locator('.route-surface').evaluate(el => ({ opacity: getComputedStyle(el).opacity, transform: getComputedStyle(el).transform }));
 await nav.getByRole('link', { name: '团队', exact: true }).click();
 await expect(nav.getByRole('link', { name: '团队', exact: true })).toHaveAttribute('aria-current', 'page');
 const entry = await page.evaluate(() => {
  const entries = (window as unknown as { routeEntries: { frames: Keyframe[] }[] }).routeEntries;
  return { count: entries.length, start: entries.at(-1)!.frames[0] };
 });
 expect(entry.count).toBe(2);
 expect(Number(entry.start.opacity)).toBeCloseTo(Number(pose.opacity), 3);
 expect(entry.start.transform).toBe(pose.transform);
 await page.emulateMedia({ reducedMotion: 'reduce' });
 await expect(page.locator('.route-surface')).toHaveAttribute('data-motion-state', 'open');
 expect(await page.locator('.route-surface').evaluate(el => getComputedStyle(el).willChange)).toBe('auto');
 expect(writes).toEqual([]); expect(errors).toEqual([]);
});

test('navigation keeps rendering while a lazy destination is loading', async ({ page }, info) => {
 const { writes, errors } = await prepare(page);
 let release!: () => void;
 let requested = false;
 const pending = new Promise<void>(resolve => { release = resolve; });
 await page.route(/\/(?:src\/features\/team\/team-page\.tsx|assets\/team-page-[^/]+\.js)(?:\?.*)?$/, async route => {
  requested = true;
  await pending;
  await route.continue();
 });
 await page.goto('/calendar');
 await expectCalendarReady(page);
 const nav = page.getByRole('navigation', { name: info.project.name === 'desktop' ? '主导航' : '移动端导航' });
 try {
  await nav.getByRole('link', { name: '团队', exact: true }).click();
  await expect.poll(() => requested).toBe(true);
  const rendering = await page.evaluate(() => new Promise<{ frames: number; elapsed: number }>(resolve => {
   const start = performance.now();
   let frames = 0;
   let frame = 0;
   const tick = () => { frames++; frame = requestAnimationFrame(tick); };
   frame = requestAnimationFrame(tick);
   setTimeout(() => {
    cancelAnimationFrame(frame);
    resolve({ frames, elapsed: performance.now() - start });
   }, 250);
  }));
  await info.attach('rendering-during-route-load', { body: JSON.stringify(rendering), contentType: 'application/json' });
  expect(rendering.frames, 'Page rendering must continue while a route module is pending').toBeGreaterThan(0);
  await expect(nav).toBeVisible();
  // A second destination must remain usable before the first module finishes loading.
  await nav.getByRole('link', { name: '智能日历', exact: true }).click();
  await expect(page).toHaveURL(/\/calendar$/);
 } finally {
  release();
 }
 await expectCalendarReady(page);
 expect(writes).toEqual([]); expect(errors).toEqual([]);
});

test('route navigation commits without waiting for a browser snapshot callback', async ({ page }, info) => {
 const { writes, errors } = await prepare(page);
 await page.addInitScript(() => {
  document.startViewTransition = () => ({
   ready: Promise.resolve(), finished: Promise.resolve(), updateCallbackDone: Promise.resolve(),
   skipTransition() {},
  });
 });
 await page.goto('/calendar');
 await expectCalendarReady(page);
 const selector = info.project.name === 'desktop' ? '.sidebar-navigation' : '.mobile-navigation';
 const destination = await page.evaluate(selector => {
  (document.querySelector(`${selector} a[href="/profile"]`) as HTMLAnchorElement).click();
  return location.pathname;
 }, selector);
 expect(destination).toBe('/profile');
 await expect(page.locator(selector).getByRole('link', { name: '我的', exact: true })).toHaveAttribute('aria-current', 'page');
 expect(writes).toEqual([]); expect(errors).toEqual([]);
});

test('page motion animates only content while scrolled navigation stays live',async({page},info)=>{
 const {writes,errors}=await prepare(page);
 await page.addInitScript(()=>{
  const animate=Element.prototype.animate;
  Element.prototype.animate=function(...args:Parameters<typeof animate>){
   const animation=animate.apply(this,args);
   if(this.classList.contains('route-surface'))animation.pause();
   return animation;
  };
 });
 await page.goto('/calendar?view=day');
 await expectCalendarReady(page);
 await page.evaluate(()=>window.scrollTo(0,document.documentElement.scrollHeight));
 expect(await page.evaluate(()=>window.scrollY)).toBeGreaterThan(0);
 const nav=page.getByRole('navigation',{name:info.project.name==='desktop'?'主导航':'移动端导航'});
 await nav.getByRole('link',{name:'我的',exact:true}).click();await expect(page).toHaveURL(/\/profile$/);
 await expect(page.locator('.route-surface')).toHaveAttribute('data-motion-state','opening');
 expect(await page.locator('.route-surface').evaluate(el=>el.getAnimations().length)).toBe(1);
 expect(await page.evaluate(()=>document.getAnimations().some(animation=>(animation.effect as KeyframeEffect)?.pseudoElement?.includes('view-transition')))).toBe(false);
 await expect(nav.getByRole('link',{name:'我的',exact:true})).toHaveAttribute('aria-current','page');
 await expect(nav).toBeVisible();
 expect(await nav.evaluate(el=>{
  const link=el.querySelector('[aria-current="page"]')!;
  const rect=link.getBoundingClientRect();
  return rect.top>=0&&rect.bottom<=innerHeight&&link.contains(document.elementFromPoint(rect.x+rect.width/2,rect.y+rect.height/2));
 })).toBe(true);
 // Let the navigation's independent selection motion settle before comparing rendered pixels.
 const indicator=nav.getByRole('link',{name:'我的',exact:true}).locator('.nav-active-indicator,.mobile-nav-indicator');
 await expect(indicator).toHaveCSS('transform','none');
 await expect(indicator).toHaveAttribute('style',/opacity:\s*1(?:;|$)/);
 await page.locator('.route-surface').evaluate(el=>el.getAnimations().forEach(animation=>{animation.currentTime=Number(animation.effect!.getTiming().duration)*.5;}));
 const output=path.resolve('.impeccable/review/web-motion');await mkdir(output,{recursive:true});
 await page.screenshot({path:path.join(output,`${info.project.name}-page-half.png`)});
 const selected=nav.getByRole('link',{name:'我的',exact:true});
 const beforeStyle = await selected.evaluate(el => {
  const plate = el.querySelector('.nav-active-indicator,.mobile-nav-indicator')!;
  return { link: el.getBoundingClientRect().toJSON(), plate: plate.getBoundingClientRect().toJSON(), style: plate.getAttribute('style'), background: getComputedStyle(el).backgroundColor, nav: getComputedStyle(el.parentElement!).backdropFilter };
 });
 const during=await selected.screenshot({path:path.join(output,`${info.project.name}-nav-during.png`)});
 await page.locator('.route-surface').evaluate(el=>el.getAnimations().forEach(animation=>animation.finish()));
 await expect(page.locator('.route-surface')).toHaveAttribute('data-motion-state','open');
 const after=await selected.screenshot({path:path.join(output,`${info.project.name}-nav-after.png`)});
 expect(await selected.evaluate(el => {
  const plate = el.querySelector('.nav-active-indicator,.mobile-nav-indicator')!;
  return { link: el.getBoundingClientRect().toJSON(), plate: plate.getBoundingClientRect().toJSON(), style: plate.getAttribute('style'), background: getComputedStyle(el).backgroundColor, nav: getComputedStyle(el.parentElement!).backdropFilter };
 })).toEqual(beforeStyle);
 // Chromium may round translucent/composited colors by one channel level during motion.
 // Compare every rendered pixel, allowing only that 1/255 rounding, not an overlay or layout shift.
 const maxChannelDifference = await maxPixelDifference(page,during,after);
 expect(maxChannelDifference).toBeLessThanOrEqual(1);
 expect(writes).toEqual([]);expect(errors).toEqual([]);
});

for(const theme of ['light','dark'] as const)test(`mobile navigation stays opaque above contrasting animated content ${theme}`,async({page},info)=>{
 test.skip(info.project.name!=='mobile','The mobile rail is not displayed on desktop');
 const {writes,errors}=await prepare(page);
 await page.addInitScript(()=>{
  const animate=Element.prototype.animate;
  Element.prototype.animate=function(...args:Parameters<typeof animate>){
   const animation=animate.apply(this,args);
   if(this.classList.contains('route-surface'))animation.pause();
   return animation;
  };
 });
 await page.goto('/calendar?view=day');
 const nav=page.getByRole('navigation',{name:'移动端导航'});
 await expect(nav).toBeVisible();
 await page.evaluate(dark=>document.documentElement.classList.toggle('dark',dark),theme==='dark');
 await nav.getByRole('link',{name:'我的',exact:true}).click();
 await expect(page.locator('.route-surface')).toHaveAttribute('data-motion-state','opening');
 await page.locator('.route-surface').evaluate(surface=>{
  // A solid probe exposes backdrop sampling independently of page length or font rendering.
  const probe=document.createElement('div');probe.setAttribute('aria-hidden','true');
  Object.assign(probe.style,{position:'fixed',inset:'0',background:'#000',pointerEvents:'none'});
  surface.append(probe);
 });
 const indicator=nav.getByRole('link',{name:'我的',exact:true}).locator('.mobile-nav-indicator');
 await expect(indicator).toHaveCSS('transform','none');
 await expect(indicator).toHaveAttribute('style',/opacity:\s*1(?:;|$)/);
 const during=await nav.screenshot();
 await page.locator('.route-surface').evaluate(el=>el.getAnimations().forEach(animation=>animation.finish()));
 await expect(page.locator('.route-surface')).toHaveAttribute('data-motion-state','open');
 const after=await nav.screenshot();
 expect(await maxPixelDifference(page,during,after)).toBeLessThanOrEqual(1);
 expect(await page.locator('html').evaluate(el=>el.classList.contains('dark'))).toBe(theme==='dark');
 const rail=await nav.evaluate(el=>({background:getComputedStyle(el).backgroundColor,backdrop:getComputedStyle(el).backdropFilter}));
 expect(rail.backdrop).toBe('none');
 expect(rail.background).not.toMatch(/(?:rgba\(|\/)/);
 expect(writes).toEqual([]);expect(errors).toEqual([]);
});

test('secondary handoffs retain the draft and interrupted drawers settle without stale overlays',async({page})=>{
 const {writes,errors}=await prepare(page);await page.goto('/calendar?new=1&time=13:00&endTime=14:00&title=prefill&category=deep_work');
 let editor=page.getByRole('dialog',{name:'新增日程',exact:true});await expect(editor).toHaveAttribute('data-motion-state','open');
 const title=editor.getByLabel('日程标题',{exact:true});await title.fill('跨界面保留的草稿');
 await editor.getByRole('button',{name:/导入课表或已有日程/}).click();
 const importer=page.locator('[role="dialog"][data-drawer-edge="right"]');await expect(importer).toHaveAttribute('data-motion-state','open');
 await expect(editor).toHaveCount(0);await page.keyboard.press('Escape');
 editor=page.getByRole('dialog',{name:'新增日程',exact:true});await expect(editor).toHaveAttribute('data-motion-state','open');
 await expect(editor.getByLabel('日程标题',{exact:true})).toHaveValue('跨界面保留的草稿');
 await expect(editor.getByLabel('开始时间',{exact:true})).toHaveValue(/T13:00$/);
 await expect(importer).toHaveCount(0);
 await page.keyboard.press('Escape');
 const discard=page.getByRole('dialog',{name:'放弃未保存的修改？'});await expect(discard).toBeVisible();
 await discard.getByRole('button',{name:'放弃修改',exact:true}).click();await expect(page.getByRole('dialog')).toHaveCount(0);
 // Reopen before the previous opening/closing animation finishes.
 await page.evaluate(()=>{
  const button=document.querySelector('.topbar-actions button[aria-label="设置"]') as HTMLButtonElement;
  button.click();
 });
 await expect(page.getByRole('dialog')).toBeAttached();
 await page.keyboard.press('Escape');
 await page.evaluate(()=>(document.querySelector('.topbar-actions button[aria-label="设置"]') as HTMLButtonElement).click());
 await expect(page.getByRole('dialog',{name:'偏好设置'})).toHaveAttribute('data-motion-state','open');
 await page.keyboard.press('Escape');await expect(page.getByRole('dialog')).toHaveCount(0);
 expect(await page.locator('.dialog-overlay').count()).toBe(0);
 expect(await page.locator('body').getAttribute('data-scroll-locked')).toBeNull();
 expect(writes).toEqual([]);expect(errors).toEqual([]);
});

test('slow-motion frames preserve opaque surfaces and symmetric entry and exit',async({page},info)=>{
 const {writes,errors}=await prepare(page);
 await page.addInitScript(()=>{
  const animate=Element.prototype.animate;
  Element.prototype.animate=function(...args:Parameters<typeof animate>){const animation=animate.apply(this,args);animation.updatePlaybackRate(.1);return animation;};
 });
 await page.goto('/calendar');await page.getByRole('button',{name:'设置',exact:true}).click();
 const panel=page.getByRole('dialog',{name:'偏好设置'});
 await expect(panel).toHaveAttribute('data-motion-state','opening');
 const output=path.resolve('.impeccable/review/web-motion');await mkdir(output,{recursive:true});
 for(const progress of [.15,.5,.85]){
  await page.locator('.dialog-overlay,.dialog-content').evaluateAll((elements,progress)=>{
   elements.forEach(el=>el.getAnimations().forEach(animation=>{animation.pause();animation.currentTime=Number(animation.effect!.getTiming().duration)*progress;}));
  },progress);
  await page.screenshot({path:path.join(output,`${info.project.name}-enter-${progress}.png`)});
  expect(await panel.evaluate(el=>getComputedStyle(el).opacity)).toBe('1');
 }
 await page.locator('.dialog-overlay,.dialog-content').evaluateAll(elements=>elements.forEach(el=>el.getAnimations().forEach(animation=>animation.finish())));
 await expect(panel).toHaveAttribute('data-motion-state','open');
 const open=(await panel.boundingBox())!;await page.keyboard.press('Escape');
 await expect(panel).toHaveAttribute('data-motion-state','closing');
 await page.locator('.dialog-overlay,.dialog-content').evaluateAll(elements=>elements.forEach(el=>el.getAnimations().forEach(animation=>{animation.pause();animation.currentTime=Number(animation.effect!.getTiming().duration)*.5;})));
 const closing=(await panel.boundingBox())!;
 if(info.project.name==='mobile'){expect(closing.y).toBeGreaterThan(open.y);expect(closing.x).toBe(open.x);}
 else{expect(closing.x).toBeGreaterThan(open.x);expect(closing.y).toBe(open.y);}
 await page.screenshot({path:path.join(output,`${info.project.name}-exit-half.png`)});
 await page.emulateMedia({reducedMotion:'reduce'});await expect(panel).toHaveCount(0);
 expect(await page.locator('.dialog-overlay').count()).toBe(0);expect(writes).toEqual([]);expect(errors).toEqual([]);
});
