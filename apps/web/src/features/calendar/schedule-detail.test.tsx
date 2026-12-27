import '@testing-library/jest-dom/vitest';
import { afterEach, expect, it, vi } from 'vitest';
import { cleanup, render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { ToastProvider } from '@/components/ui/toast';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import type { ApiComponents } from '@/api/client';
import { ScheduleDetail } from './schedule-detail';
import { readReceipts, removalWindow, restoreSchedule as restore, RecentRemovals } from './recent-removals';
import { useAuthStore } from '@/stores/auth-store';
import { useAssistantBridgeStore } from '@/stores/assistant-bridge-store';

type Item = ApiComponents['ScheduleItemDTO'];
const item: Item = {
  id: 'detail-item', userId: 'self', title: '跨日方案评审', notes: '确认接口边界\n记录评审结论',
  category: 'meeting', cognitiveLoad: 'high', flexibility: 'focus_shield', status: 'in_progress',
  startAt: '2026-11-23T15:30:00Z', endAt: '2026-11-23T16:30:00Z', durationMinutes: 60,
  reminderMinutes: 1440, deadlineAt: '2026-11-23T16:00:00Z',
  presentation: { attributeTag: 'review', goalId: 'goal-1', goalTitle: '完成原型评审' },
  createdAt: '2026-11-22T01:00:00Z', updatedAt: '2026-11-23T02:00:00Z',
};
const restoreSchedule = (row: Item) => restore({ ...row, savedAt: Date.now() });
const caches: QueryClient[] = [];
afterEach(() => { cleanup(); caches.splice(0).forEach(cache => cache.clear()); vi.unstubAllGlobals(); useAuthStore.getState().clearSession(); });
function mount(overrides: Partial<Item> = {}, handlers: { onClose?: () => void; onEdit?: (item: Item) => void } = {}) {
  const cache = new QueryClient({ defaultOptions: { mutations: { retry: false } } }); caches.push(cache);
  return render(<QueryClientProvider client={cache}><ScheduleDetail id={item.id} item={{ ...item, ...overrides }} onClose={handlers.onClose ?? (() => {})} onEdit={handlers.onEdit ?? (() => {})}/></QueryClientProvider>);
}

it('shows saved attribute, actual in-progress status, goal and both cross-day endpoints', () => {
  mount(); const container = screen.getByRole('dialog', { name: '日程详情' });
  expect(screen.getByRole('heading', { name: item.title })).toBeTruthy();
  expect(screen.getByText('进行中', { exact: true })).toBeTruthy();
  expect(screen.getByText('方案评审', { exact: true })).toBeTruthy();
  expect(screen.getByText('完成原型评审', { exact: true })).toBeTruthy();
  expect(screen.getByText(/本机目标/)).toBeTruthy();
  expect(container.querySelector(`time[datetime="${item.startAt}"]`)?.textContent).toBe('23:30');
  expect(container.querySelector(`time[datetime="${item.endAt}"]`)?.textContent).toBe('00:30');
  expect(screen.getByText('11月24日星期二', { exact: true })).toBeTruthy();
  expect(container.querySelector('.schedule-detail')?.getAttribute('style')).toContain('--event-accent: #7d5689');
  expect(screen.getByText('Asia/Shanghai', { exact: true })).toBeTruthy();
});

it('launches contextual adjustment without writing or auto-sending a detail action', async () => {
  useAuthStore.getState().setSession('token', { id:'self',displayName:'用户',email:'self@example.com',timezone:'Asia/Shanghai',themeMode:'light',createdAt:item.createdAt,updatedAt:item.updatedAt });
  const fetcher=vi.fn(),onClose=vi.fn(); vi.stubGlobal('fetch',fetcher);
  mount({}, {onClose});
  await userEvent.click(screen.getByRole('button',{name:'让 AI 调整此日程'}));
  expect(useAssistantBridgeStore.getState().uiContext).toMatchObject({activeRoute:'/calendar',focusedDay:'2026-11-23',selectedItemId:item.id,selectedItemTitle:item.title});
  expect(useAssistantBridgeStore.getState().launchRequest?.autoSend).not.toBe(true);
  expect(onClose).toHaveBeenCalledOnce(); expect(fetcher).not.toHaveBeenCalled();
});

it('shows the actual cross-day reminder instant, deadline conflict and delivery limitation', () => {
  mount(); const container = screen.getByRole('dialog', { name: '日程详情' });
  expect(container.querySelector('time[datetime="2026-11-22T15:30:00.000Z"]')?.textContent).toContain('2026年11月22日 23:30');
  expect(screen.getByText(/当前未接入系统通知/)).toBeTruthy();
  expect(container.querySelector(`time[datetime="${item.deadlineAt}"]`)?.textContent).toContain('2026年11月24日 00:00');
  expect(screen.getByText('安排结束晚于截止时间')).toBeTruthy();
  expect(screen.queryByText('独立日程')).toBeNull();
});

it.each([
  ['flexible', '排期灵活性微调', /确认后.*调整/],
  ['hard_locked', '硬约束防挤压锁定', /保持原定时段/],
  ['focus_shield', '深度专注保护', /专注保护/],
] as const)('describes only the saved %s protection mode', (flexibility, label, explanation) => {
  mount({ flexibility });
  const section = screen.getByRole('region', { name: '排期保护' });
  expect(within(section).getByText(label, { exact: true })).toBeTruthy();
  expect(section.textContent).toMatch(explanation);
  expect(within(section).queryByRole('switch')).toBeNull();
});

it('shows explicit empty values without fabricating goals, notes or reminders', () => {
  mount({ notes: '', deadlineAt: undefined, reminderMinutes: 0, presentation: undefined, status: 'planned', category: 'routine' });
  expect(screen.getByText('待完成', { exact: true })).toBeTruthy();
  for (const label of ['未设置提醒', '未设置截止时间', '未关联目标', '暂无备注']) expect(screen.getByText(label, { exact: true })).toBeTruthy();
  expect(screen.queryByText('完成原型评审')).toBeNull();
  expect(screen.getByText('日常事务', { exact: true })).toBeTruthy();
});

it.each([['planned', '标记完成', 'completed'], ['in_progress', '标记完成', 'completed'], ['completed', '重新打开', 'planned'], ['cancelled', '恢复日程', 'planned']] as const)(
  'saves the intended status from %s', async (status, label, nextStatus) => {
    const bodies: unknown[] = [], onClose = vi.fn();
    vi.stubGlobal('fetch', vi.fn(async (request: Request) => { bodies.push(await request.json()); return new Response(JSON.stringify({ item: { ...item, status: nextStatus } }), { status: 200, headers: { 'Content-Type': 'application/json' } }); }));
    mount({ status }, { onClose });
    await userEvent.click(screen.getByRole('button', { name: label }));
    await waitFor(() => expect(onClose).toHaveBeenCalledOnce());
    expect(bodies).toEqual([{ status: nextStatus }]);
  },
);

it('keeps a failed update visible and permits retry', async () => {
  const onClose = vi.fn();
  vi.stubGlobal('fetch', vi.fn(async () => new Response(JSON.stringify({ type: 'about:blank', title: 'Service unavailable', status: 503, code: 'UNAVAILABLE', detail: '状态保存失败，请重试' }), { status: 503, headers: { 'Content-Type': 'application/json' } })));
  mount({}, { onClose }); await userEvent.click(screen.getByRole('button', { name: '标记完成' }));
  expect(await screen.findByRole('alert')).toHaveTextContent('状态保存失败，请重试');
  expect(onClose).not.toHaveBeenCalled();
  expect(screen.getByRole('button', { name: '标记完成' })).not.toBeDisabled();
});

it('allows cancelling delete confirmation before issuing any write', async () => {
  const fetch = vi.fn(); vi.stubGlobal('fetch', fetch); mount(); const user = userEvent.setup();
  await user.click(screen.getByRole('button', { name: '删除日程' }));
  await user.click(screen.getByRole('button', { name: '保留日程' }));
  expect(screen.getByRole('button', { name: '删除日程' })).toBeTruthy();
  expect(fetch).not.toHaveBeenCalled();
});

it('requires a second confirmation to delete and preserves the team restriction', async () => {
  const onClose = vi.fn();
  signedIn();
  const fetch = vi.fn(async () => Response.json({item:{...item,status:"cancelled",updatedAt:"2026-11-24T02:00:00Z"}})); vi.stubGlobal('fetch', fetch);
  const view = mount({}, { onClose }); const user = userEvent.setup();
  await user.click(screen.getByRole('button', { name: '删除日程' })); expect(fetch).not.toHaveBeenCalled();
  await user.click(screen.getByRole('button', { name: '确认删除' }));
  await waitFor(() => expect(onClose).toHaveBeenCalledOnce()); view.unmount();
  mount({ meetingProposalId: 'meeting-1' });
  expect(screen.getByRole('button', { name: '删除日程' })).toBeDisabled();
  expect(screen.getByText(/团队会议请前往团队页/)).toBeTruthy();
});

it('clears a deletion failure when the user chooses to keep the schedule', async () => {
  signedIn();
  vi.stubGlobal('fetch', vi.fn(async () => new Response(JSON.stringify({ type: 'about:blank', title: 'Unavailable', status: 503, code: 'SERVICE_UNAVAILABLE', detail: '删除暂时失败' }), { status: 503, headers: { 'Content-Type': 'application/json' } })));
  mount(); const user = userEvent.setup();
  await user.click(screen.getByRole('button', { name: '删除日程' }));
  await user.click(screen.getByRole('button', { name: '确认删除' }));
  expect(await screen.findByText('删除暂时失败')).toBeTruthy();
  await user.click(screen.getByRole('button', { name: '保留日程' }));
  expect(screen.queryByText('删除暂时失败')).toBeNull();
});

it('hands the complete saved item to the editor and reveals original record timestamps', async () => {
  const onEdit = vi.fn(); mount({}, { onEdit }); const container = screen.getByRole('dialog', { name: '日程详情' }); const user = userEvent.setup();
  await user.click(screen.getByText('记录信息', { exact: true }));
  for (const value of [item.createdAt, item.updatedAt]) expect(container.querySelector(`time[datetime="${value}"]`)).toBeTruthy();
  await user.click(screen.getByRole('button', { name: '编辑日程' }));
  expect(onEdit).toHaveBeenCalledWith(item);
});

it('scopes an initial deletion request to its item and clears it when the detail closes', async () => {
  const fetch = vi.fn(); vi.stubGlobal('fetch', fetch);
  const cache = new QueryClient(); caches.push(cache);
  const nextItem = { ...item, id: 'another-detail', title: '另一项安排' };
  const detail = (saved: Item, open = true, initialConfirmDelete = true) => <QueryClientProvider client={cache}><ScheduleDetail id={saved.id} item={saved} open={open} initialConfirmDelete={initialConfirmDelete} onClose={vi.fn()} onEdit={vi.fn()}/></QueryClientProvider>;
  const view = render(detail(item));
  expect(screen.getByRole('alert')).toHaveTextContent(`确定删除「${item.title}」`);
  view.rerender(detail(nextItem));
  expect(screen.queryByRole('button', { name: '确认删除' })).toBeNull();
  expect(screen.getByRole('button', { name: '删除日程' })).toBeEnabled();
  await userEvent.click(screen.getByRole('button', { name: '删除日程' }));
  expect(screen.getByRole('alert')).toHaveTextContent('确定删除「另一项安排」');
  view.rerender(detail(nextItem, false, false));
  view.rerender(detail(nextItem, true, false));
  expect(screen.queryByRole('button', { name: '确认删除' })).toBeNull();
  expect(screen.getByRole('button', { name: '删除日程' })).toBeEnabled();
  expect(fetch).not.toHaveBeenCalled();
});

it('rejects an initial deletion request for a team meeting', () => {
  const cache = new QueryClient(); caches.push(cache);
  render(<QueryClientProvider client={cache}><ScheduleDetail id={item.id} item={{ ...item, meetingProposalId: 'meeting-1' }} initialConfirmDelete onClose={vi.fn()} onEdit={vi.fn()}/></QueryClientProvider>);
  expect(screen.getByRole('button', { name: '删除日程' })).toBeDisabled();
  expect(screen.queryByRole('button', { name: '确认删除' })).toBeNull();
  expect(screen.getByText(/团队会议请前往团队页/)).toBeVisible();
});

function signedIn() {
  useAuthStore.getState().setSession('token', { id:item.userId, displayName:'用户', email:'self@example.com',
    timezone:'Asia/Shanghai', themeMode:'light', createdAt:item.createdAt, updatedAt:item.updatedAt });
}

it('restores the original row after deletion with a version and overlap guard', async () => {
  signedIn();
  const removed = { ...item, status:'cancelled', updatedAt:'2026-11-23T10:00:00Z' };
  const requests: Request[] = [];
  vi.stubGlobal('fetch', async (request: Request) => {
    requests.push(request.clone());
    if (requests.length === 1) return Response.json({item:removed});
    return Response.json(request.method === 'GET' ? {items:[removed]} : {item});
  });
  const cache = new QueryClient();
  caches.push(cache);
  const view = render(<QueryClientProvider client={cache}>
    <ScheduleDetail id={item.id} item={item} onClose={() => {}} onEdit={() => {}} />
  </QueryClientProvider>);
  const user = userEvent.setup();
  await user.click(screen.getByRole('button', {name:'删除日程'}));
  await user.click(screen.getByRole('button', {name:'确认删除'}));
  await waitFor(() => expect(readReceipts(item.userId)).toHaveLength(1));
  const raw = sessionStorage.getItem('shixu:calendar-undo:v1')!;
  expect(raw).not.toContain(item.title);
  expect(raw).not.toContain(item.notes);
  expect(raw).toContain(removed.updatedAt);
  cache.removeQueries({queryKey:['recent-removals', item.userId]});
  view.rerender(<QueryClientProvider client={cache}><RecentRemovals timezone="Asia/Shanghai" /></QueryClientProvider>);
  await user.click(await screen.findByRole('button', {name:'撤销删除'}));
  await waitFor(() => expect(screen.queryByRole('button', {name:'撤销删除'})).toBeNull());
  expect(requests.map(r => r.method)).toEqual(['PATCH','GET','PATCH']);
  expect(await requests[0].json()).toEqual({ status: "cancelled" });
  expect(requests[0].headers.get('X-Expected-Updated-At')).toBe(item.updatedAt);
  expect(requests[1].url).toContain('includeCancelled=true');
  expect(requests[2].headers.get('X-Expected-Updated-At')).toBe(removed.updatedAt);
  expect(requests[2].headers.get('X-Require-Conflict-Free')).toBe('true');
  expect(await requests[2].json()).toEqual({status:'in_progress'});
});

it('refuses cross-account, managed and changed items, and skips an already restored item', async () => {
  signedIn();
  const fetcher = vi.fn().mockResolvedValueOnce(Response.json({items:[{...item,status:'cancelled',title:'另一设备修改'}]}))
    .mockResolvedValueOnce(Response.json({items:[item]}));
  vi.stubGlobal('fetch', fetcher);
  await expect(restoreSchedule({...item,userId:'other'})).rejects.toThrow();
  await expect(restoreSchedule({...item,meetingProposalId:'managed'})).rejects.toThrow();
  expect(fetcher).not.toHaveBeenCalled();
  await expect(restoreSchedule(item)).rejects.toThrow('日程内容已经变化');
  await expect(restoreSchedule(item)).resolves.toContain('无需重复操作');
  expect(fetcher.mock.calls.map(([r]) => r.method)).toEqual(['GET','GET']);
});

it('retains the removal after an overlap and rechecks the server before retrying', async () => {
  signedIn();
  const cache = new QueryClient();
  caches.push(cache);
  const ticket = {...item,savedAt:Date.now()};
  cache.setQueryData(['recent-removals',item.userId], [ticket]);
  const cancelled = { ...item, status: 'cancelled' };
  const fetcher = vi.fn()
    .mockResolvedValueOnce(Response.json({items:[cancelled]}))
    .mockResolvedValueOnce(Response.json({type:'about:blank',code:'CONFLICT_SCHEDULE_OVERLAP',
      detail:'原时段已有安排',status:409,title:'Conflict'}, {status:409}))
    .mockResolvedValueOnce(Response.json({items:[item]}));
  vi.stubGlobal('fetch', fetcher);
  render(<QueryClientProvider client={cache}><RecentRemovals timezone="Asia/Shanghai" /></QueryClientProvider>);
  const user = userEvent.setup();
  await user.click(screen.getByRole('button',{name:'撤销删除'}));
  expect(await screen.findByRole('alert')).toBeVisible();
  expect(cache.getQueryData(['recent-removals',item.userId])).toEqual([ticket]);
  await user.click(screen.getByRole('button',{name:'重新核对并恢复'}));
  await waitFor(() => expect(screen.queryByRole('button',{name:'撤销删除'})).toBeNull());
  expect(fetcher.mock.calls.map(([r]) => r.method)).toEqual(['GET','PATCH','GET']);
});

it('aborts restoration when identity changes while verifying the original item', async () => {
  signedIn();
  const fetcher = vi.fn(async () => {
    useAuthStore.getState().clearSession();
    return Response.json({items:[{...item, status:'cancelled'}]});
  });
  vi.stubGlobal('fetch', fetcher);
  await expect(restoreSchedule(item)).rejects.toThrow('账号或日程已变化');
  expect(fetcher).toHaveBeenCalledTimes(1);
});

it('rejects a newer cancellation even if title and time match', async () => {
  signedIn();
  const fetcher = vi.fn().mockResolvedValue(Response.json({items:[{...item,status:'cancelled',updatedAt:'2026-11-23T02:00:00.000001Z'}]}));
  vi.stubGlobal('fetch', fetcher);
  await expect(restoreSchedule(item)).rejects.toThrow('内容已经变化');
  expect(fetcher).toHaveBeenCalledTimes(1);
});

it('expires receipts at the boundary, rejects future and malformed records and clears on logout', () => {
  signedIn();
  const now = Date.now();
  const spy = vi.spyOn(Date,'now').mockReturnValue(now);
  try {
    const key = 'shixu:calendar-undo:v1';
    sessionStorage.setItem(key, JSON.stringify([null, { ...item, savedAt:now+1 },
      {...item, savedAt:now-removalWindow}, {...item, savedAt:now-removalWindow+1},
      {...item,userId:'other',savedAt:now}]));
    expect(readReceipts(item.userId)).toHaveLength(1);
    useAuthStore.getState().clearSession();
    expect(sessionStorage.getItem(key)).toBeNull();
  } finally { spy.mockRestore(); }
});

it('does not write if the deadline passes while reading the server', async () => {
  signedIn();
  const start = Date.now();
  const spy = vi.spyOn(Date,'now').mockReturnValue(start);
  try {
    const fetcher = vi.fn(async () => {
      spy.mockReturnValue(start + removalWindow);
      return Response.json({items:[{...item,status:'cancelled'}]});
    });
    vi.stubGlobal('fetch',fetcher);
    await expect(restore({...item,savedAt:start})).rejects.toThrow('已过期');
    expect(fetcher).toHaveBeenCalledTimes(1);
  } finally { spy.mockRestore(); }
});

function mountHistory() {
  const cache = new QueryClient();
  caches.push(cache);
  return render(<QueryClientProvider client={cache}><RecentRemovals timezone="Asia/Shanghai" /></QueryClientProvider>);
}

it('distinguishes same-time receipts after reload without showing private fields', async () => {
  signedIn();
  const key = 'shixu:calendar-undo:v1';
  const now = Date.now();
  sessionStorage.setItem(key, JSON.stringify([{...item,savedAt:now}, {...item,id:'second',status:'completed',savedAt:now-1000}]));
  mountHistory();
  await userEvent.click(screen.getByText(/其他删除记录/));
  expect(screen.getByText(/原状态为进行中/)).toBeVisible();
  expect(screen.getByText(/原状态为已完成/)).toBeVisible();
  expect(screen.getAllByText(/23:30–2026-11-24 00:30/)).toHaveLength(2);
  expect(screen.getAllByText(/前可撤销/)).toHaveLength(2);
  expect(screen.queryByText(item.title)).toBeNull();
  expect(sessionStorage.getItem(key)).not.toContain(item.title);
  expect(JSON.parse(sessionStorage.getItem(key)!)[0]).not.toHaveProperty('notes');
});

it.each([-1000, removalWindow])('rechecks on resume after a clock change of %i ms', async shift => {
  signedIn();
  const start = Date.now();
  const clock = vi.spyOn(Date,'now').mockReturnValue(start);
  try {
    sessionStorage.setItem('shixu:calendar-undo:v1', JSON.stringify([{...item,savedAt:start}]));
    mountHistory();
    expect(screen.getByRole('button',{name:'撤销删除'})).toBeEnabled();
    clock.mockReturnValue(start + shift);
    document.dispatchEvent(new Event('visibilitychange'));
    await waitFor(() => expect(screen.queryByRole('button',{name:'撤销删除'})).toBeNull());
    clock.mockReturnValue(start);
    expect(readReceipts(item.userId)).toHaveLength(0);
  } finally { clock.mockRestore(); }
});

it('recovers after a lost response by reading the result without duplicating the write', async () => {
  signedIn();
  const verbs: string[] = [];
  let remote = { ...item, status:'cancelled' as Item['status'] };
  vi.stubGlobal('fetch', async (req: Request) => {
    verbs.push(req.method);
    if (req.method === 'GET') return Response.json({items:[remote]});
    remote = {...item};
    throw new TypeError('test response dropped');
  });
  await expect(restoreSchedule(item)).rejects.toThrow();
  await expect(restoreSchedule(item)).resolves.toContain('无需重复操作');
  expect(verbs).toEqual(['GET','PATCH','GET']);
});

it('preserves a concurrent edit when a second client wins the race before PATCH', async () => {
  signedIn();
  const verbs: string[] = [];
  const remote = {...item,status:'cancelled'};
  vi.stubGlobal('fetch', async (req: Request) => {
    verbs.push(req.method);
    if (req.method === 'GET') return Response.json({items:[remote]});
    expect(req.headers.get('X-Expected-Updated-At')).toBe(item.updatedAt);
    remote.updatedAt = '2026-11-23T02:00:01.000002Z';
    return Response.json({type:'about:blank',title:'Conflict',detail:'版本已变化',status:409,code:'CONFLICT'}, {status:409});
  });
  await expect(restoreSchedule(item)).rejects.toThrow();
  await expect(restoreSchedule(item)).rejects.toThrow('内容已经变化');
  expect(verbs).toEqual(['GET','PATCH','GET']);
});

it.each(['normal','expired','newer','session'])('误移除后仅找回本账号有效的原记录：%s', async mode => {
  signedIn();
  const cache = new QueryClient();
  caches.push(cache);
  const ticket = {...item, savedAt:Date.now()};
  const query = ['recent-removals',item.userId];
  cache.setQueryData(query,[ticket]);
  const fetch = vi.fn();
  vi.stubGlobal('fetch',fetch);
  const user = userEvent.setup();
  render(<QueryClientProvider client={cache}><ToastProvider><RecentRemovals timezone="Asia/Shanghai"/></ToastProvider></QueryClientProvider>);
  await user.click(screen.getByRole('button',{name:'移除此记录'}));
  expect(cache.getQueryData(query)).toEqual([]);
  const replacement = {...ticket, updatedAt:'2026-11-25T03:00:00Z'};
  if (mode==='newer') cache.setQueryData(query,[replacement]);
  if (mode==='session') { useAuthStore.getState().clearSession(); signedIn(); }
  const clock = mode==='expired' ? vi.spyOn(Date,'now').mockReturnValue(ticket.savedAt + 13_000) : undefined;
  try {
    await user.click(screen.getByRole('button',{name:'找回记录'}));
    expect(cache.getQueryData(query)).toEqual(mode==='normal' ? [ticket] : mode==='newer' ? [replacement] : []);
    expect(fetch).not.toHaveBeenCalled();
    if (mode==='normal') {
      expect(readReceipts(item.userId)[0].savedAt).toBe(ticket.savedAt);
      expect(sessionStorage.getItem('shixu:calendar-undo:v1')).not.toContain(item.title);
    }
  } finally { clock?.mockRestore(); }
});
