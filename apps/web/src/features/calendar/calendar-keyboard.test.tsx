import '@testing-library/jest-dom/vitest';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { MemoryRouter } from 'react-router-dom';
import type { ApiComponents } from '@/api/client';
import { CalendarPage } from './calendar-page';
import { TimeMap } from './time-map';

type Item = ApiComponents['ScheduleItemDTO'];
const item: Item = {
  id: 'keyboard-personal', userId: 'self', title: '键盘个人安排', notes: '',
  startAt: '2027-01-31T01:00:00Z', endAt: '2027-01-31T02:00:00Z',
  category: 'deep_work', cognitiveLoad: 'medium', flexibility: 'flexible', status: 'planned',
  durationMinutes: 60, reminderMinutes: 10,
  createdAt: '2026-11-23T00:00:00Z', updatedAt: '2026-11-23T00:00:00Z',
};
const teamItem: Item = {
  ...item, id: 'keyboard-team', title: '键盘团队会议', category: 'meeting',
  startAt: '2027-01-31T03:00:00Z', endAt: '2027-01-31T04:00:00Z',
  meetingProposalId: 'meeting-proposal',
};
let cache: QueryClient | undefined;
let requests: Request[];
beforeEach(() => {
  localStorage.clear();
  requests = [];
  vi.stubGlobal('fetch', vi.fn(async (request: Request) => {
    requests.push(request);
    const url = new URL(request.url);
    const body = url.pathname.includes('rescue/history') ? { snapshots: [] }
      : url.pathname.includes('/schedule/items') ? { items: [item, teamItem] }
        : { localDay: '2027-01-31', score: 70, dataFreshness: 'baseline_only', hourlyCurve: [], focusShields: [] };
    return new Response(JSON.stringify(body), { headers: { 'Content-Type': 'application/json' } });
  }));
});
afterEach(() => { cleanup(); cache?.clear(); cache = undefined; vi.unstubAllGlobals(); localStorage.clear(); });

function mountCalendar() {
  cache = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  return render(<QueryClientProvider client={cache}><MemoryRouter initialEntries={['/calendar?day=2027-01-31&view=day']}><CalendarPage/></MemoryRouter></QueryClientProvider>);
}
const writes = () => requests.filter(request => request.method !== 'GET');

it.each(['Delete', 'Backspace'])('opens personal deletion confirmation with %s and keeps the schedule without writing', async key => {
  mountCalendar(); const user = userEvent.setup();
  const block = await screen.findByRole('button', { name: '键盘个人安排 09:00至10:00' });
  block.focus();
  await user.keyboard(`{${key}}`);
  const detail = await screen.findByRole('dialog', { name: '日程详情' });
  expect(within(detail).getByRole('alert')).toHaveTextContent('确定删除「键盘个人安排」？删除后 30 分钟内可在此标签页撤销，最多保留 5 条。');
  expect(within(detail).getByRole('button', { name: '确认删除' })).toBeEnabled();
  expect(writes()).toEqual([]);
  await user.click(within(detail).getByRole('button', { name: '保留日程' }));
  expect(within(detail).getByRole('button', { name: '删除日程' })).toBeEnabled();
  expect(within(detail).queryByRole('button', { name: '确认删除' })).toBeNull();
  expect(writes()).toEqual([]);
});

it('opens team details with Delete while retaining disabled deletion and the team guidance', async () => {
  mountCalendar(); const user = userEvent.setup();
  (await screen.findByRole('button', { name: '键盘团队会议 11:00至12:00' })).focus();
  await user.keyboard('{Delete}');
  const detail = await screen.findByRole('dialog', { name: '日程详情' });
  expect(within(detail).getByRole('button', { name: '删除日程' })).toBeDisabled();
  expect(within(detail).queryByRole('button', { name: '确认删除' })).toBeNull();
  expect(within(detail).getByText(/团队会议请前往团队页/)).toBeVisible();
  expect(writes()).toEqual([]);
});

it.each(['{Enter}', ' '])('retains native event button activation with %s', async key => {
  mountCalendar(); const user = userEvent.setup();
  (await screen.findByRole('button', { name: '键盘个人安排 09:00至10:00' })).focus();
  await user.keyboard(key);
  const detail = await screen.findByRole('dialog', { name: '日程详情' });
  expect(within(detail).getByRole('button', { name: '删除日程' })).toBeEnabled();
  expect(within(detail).queryByRole('button', { name: '确认删除' })).toBeNull();
  expect(writes()).toEqual([]);
});

it('clears the keyboard confirmation before an ordinary reopen or another event', async () => {
  mountCalendar(); const user = userEvent.setup();
  const personal = await screen.findByRole('button', { name: '键盘个人安排 09:00至10:00' });
  personal.focus(); await user.keyboard('{Delete}');
  let detail = await screen.findByRole('dialog', { name: '日程详情' });
  expect(within(detail).getByRole('button', { name: '保留日程' })).toBeVisible();
  await user.click(within(detail).getByRole('button', { name: '关闭' }));
  await waitFor(() => expect(screen.queryByRole('dialog', { name: '日程详情' })).toBeNull());
  await user.click(personal);
  detail = await screen.findByRole('dialog', { name: '日程详情' });
  expect(within(detail).getByRole('button', { name: '删除日程' })).toBeEnabled();
  expect(within(detail).queryByRole('button', { name: '确认删除' })).toBeNull();
  await user.click(within(detail).getByRole('button', { name: '关闭' }));
  await waitFor(() => expect(screen.queryByRole('dialog', { name: '日程详情' })).toBeNull());
  await user.click(screen.getByRole('button', { name: '键盘团队会议 11:00至12:00' }));
  detail = await screen.findByRole('dialog', { name: '日程详情' });
  expect(within(detail).getByRole('button', { name: '删除日程' })).toBeDisabled();
  expect(within(detail).queryByRole('button', { name: '确认删除' })).toBeNull();
  expect(writes()).toEqual([]);
});

it.each(['Delete', 'Backspace'])('prevents the default and bubbling for an event %s request', key => {
  const onRequestDelete = vi.fn(), onEdit = vi.fn(), onCreate = vi.fn(), parentKeyDown = vi.fn();
  render(<div onKeyDown={parentKeyDown}><TimeMap days={['2027-01-31']} items={[item]} timezone='Asia/Shanghai' showEnergy={false} onEdit={onEdit} onCreate={onCreate} onRequestDelete={onRequestDelete}/></div>);
  const block = screen.getByRole('button', { name: '键盘个人安排 09:00至10:00' });
  expect(fireEvent.keyDown(block, { key, cancelable: true })).toBe(false);
  expect(onRequestDelete).toHaveBeenCalledExactlyOnceWith(item);
  expect(onEdit).not.toHaveBeenCalled();
  expect(onCreate).not.toHaveBeenCalled();
  expect(parentKeyDown).not.toHaveBeenCalled();
});

it.each(['Delete', 'Backspace'])('suppresses event %s requests during rescue preview', async key => {
  const onRequestDelete = vi.fn(), onEdit = vi.fn(), user = userEvent.setup();
  const rescuePreview: ApiComponents['RescueOptionPlan'] = {
    strategy: 'protect_deadline', optionHash: 'preview', feasible: true, movedCount: 0,
    deferredCount: 0, recoveryMinutes: 0, overdueRiskCount: 0, energyMatchScore: 80, fatigueRiskLevel: 'low', recommended: false, explanationTags: [], summary: '救援预览', diffItems: [],
  };
  render(<TimeMap days={['2027-01-31']} items={[item]} timezone='Asia/Shanghai' showEnergy={false} onEdit={onEdit} onCreate={vi.fn()} onRequestDelete={onRequestDelete} rescuePreview={rescuePreview}/>);
  screen.getByRole('button', { name: '键盘个人安排 09:00至10:00' }).focus();
  await user.keyboard(`{${key}}`);
  expect(onRequestDelete).not.toHaveBeenCalled();
  expect(onEdit).not.toHaveBeenCalled();
  expect(writes()).toEqual([]);
});

it('documents keyboard deletion in the calendar help', () => {
  const { container } = render(<TimeMap days={['2027-01-31']} items={[]} timezone='Asia/Shanghai' showEnergy={false} onEdit={vi.fn()} onCreate={vi.fn()}/>);
  expect(container).toHaveTextContent('聚焦日程按 Delete 可发起删除确认');
});

it('closes the topmost filter before collapsing tools and returns focus to the trigger', async () => {
  mountCalendar();
  const user = userEvent.setup();
  const toggle = document.querySelector<HTMLButtonElement>('.calendar-tools-toggle')!;
  await user.click(toggle);
  const filter = screen.getByRole('button', { name:'筛选' });
  await user.click(filter);
  expect(filter).toHaveAttribute('aria-expanded','true');
  await user.keyboard('{Escape}');
  expect(filter).toHaveFocus();
  expect(toggle).toHaveAttribute('aria-expanded','true');
  await user.keyboard('{Escape}');
  expect(toggle).toHaveAttribute('aria-expanded','false');
  expect(toggle).toHaveFocus();
  expect(writes()).toHaveLength(0);
});

it('周视图聚合重叠项，键盘可逐项打开，首尾相接的下一项仍独立', async () => {
  const user = userEvent.setup(), edit = vi.fn();
  const next = {...item, id:'next', title:'衔接任务', startAt:item.endAt, endAt:'2027-01-31T03:00:00Z'};
  const rows = Array.from({length:4}, (_,i) => ({...item,id:'event-'+i,title:'任务'+i}));
  render(<TimeMap days={['2027-01-31','2027-02-01']} items={[...rows,next,{...item,id:'gone',status:'cancelled'}]}
    timezone="Asia/Shanghai" showEnergy={false} onEdit={edit} onCreate={vi.fn()} onMoveOrResize={vi.fn()}/>);
  const group = screen.getByRole('button',{name:/4 项重叠日程/});
  expect(screen.getByRole('button',{name:/衔接任务/})).toBeTruthy();
  group.focus();
  await user.keyboard('{Enter}');
  for (const row of rows) expect(screen.getByRole('button',{name:new RegExp(row.title)})).toBeTruthy();
  await user.keyboard('{Escape}');
  await waitFor(()=>expect(group).toHaveFocus());
  await user.click(group);
  await user.click(screen.getByRole('button',{name:/任务2/}));
  expect(edit).toHaveBeenCalledWith(rows[2]);
  await waitFor(()=>expect(screen.queryByRole('dialog')).toBeNull());
  await user.click(group);
  await user.click(screen.getByText('并排调整时间'));
  await waitFor(()=>expect(screen.queryByRole('dialog')).toBeNull());
  expect(screen.getByRole('button',{name:/任务2 09:00/})).toBeTruthy();
  await user.click(screen.getByText('合并重叠日程'));
  expect(screen.getByRole('button',{name:/4 项重叠日程/})).toBeTruthy();
});

it('重叠按钮与相邻短安排共享触控区域时，仍能看到每一项且不误报冲突数', async () => {
  const early = {...item,endAt:'2027-01-31T01:10:00Z',durationMinutes:10};
  const next = {...early,id:'next',title:'紧接的短安排',startAt:early.endAt,endAt:'2027-01-31T01:20:00Z'};
  render(<TimeMap days={['2027-01-31','2027-02-01']} items={[early,{...early,id:'parallel'},next]}
    timezone="Asia/Shanghai" showEnergy={false} onEdit={vi.fn()} onCreate={vi.fn()}/>);
  expect(screen.queryByRole('button',{name:/3 项重叠日程/})).toBeNull();
  await userEvent.setup().click(screen.getByRole('button',{name:/3 项时段安排/}));
  expect(screen.getByRole('button',{name:/紧接的短安排/})).toBeTruthy();
});
