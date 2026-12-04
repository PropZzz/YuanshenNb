import { useAuthStore } from "@/stores/auth-store";
import { useRealtimeConnection } from "@/api/realtime-status";
import { Button } from "@/components/ui/button";
import { ErrorState, LoadingState } from "@/components/ui/states";
import { RefreshCw } from "@/components/ui/reference-icons";
import { useRecentReviewSummary } from "./queries";
import "./review.css";

const sourceLabels = { health_connect: "Health Connect", ble_gatt: "BLE 心率设备", none: "尚未收到独立 App 穿戴同步" } as const;
const connectionLabels = { connected: "已连接", connecting: "连接中", reconnecting: "重连中", disconnected: "未连接" } as const;
function exactTime(value: string | null, timezone: string) {
  return value ? new Intl.DateTimeFormat("zh-CN", { timeZone: timezone, year: "numeric", month: "2-digit", day: "2-digit", hour: "2-digit", minute: "2-digit", second: "2-digit", hourCycle: "h23" }).format(new Date(value)) : "尚未同步";
}
function relativeTime(value: string) {
  const minutes = Math.floor((Date.now() - Date.parse(value)) / 60_000);
  if (minutes >= 0 && minutes < 1) return "刚刚";
  if (Math.abs(minutes) < 60) return `${Math.abs(minutes)} 分钟${minutes < 0 ? "后（请核对时钟）" : "前"}`;
  const hours = Math.floor(Math.abs(minutes) / 60);
  return `${hours < 24 ? hours : Math.floor(hours / 24)} ${hours < 24 ? "小时" : "天"}${minutes < 0 ? "后（请核对时钟）" : "前"}`;
}

export function IndependentAppSync({ embedded = false }: { embedded?: boolean }) {
  const summary = useRecentReviewSummary();
  const connection = useRealtimeConnection();
  const guest = useAuthStore(state => state.status === "guest");
  const Heading = embedded ? "h3" : "h2";
  const data = summary.isError ? undefined : summary.data;
  const wearable = data?.wearable;
  return <section className={`wearable-sync-channel ${embedded ? "is-embedded" : "legacy-card"}`} aria-label="独立 App 穿戴同步通道">
    <div className="wearable-sync-heading"><Heading>独立 App 穿戴同步通道</Heading><Button variant="ghost" size="icon" aria-label="刷新独立 App 同步摘要" pending={summary.isFetching} onClick={() => void summary.refetch()}><RefreshCw size={15} /></Button></div>
    {summary.isPending ? <LoadingState label="正在读取独立 App 同步摘要" /> : summary.isError ? <ErrorState error={summary.error} retry={() => void summary.refetch()} /> : wearable && data ? <>
      <span className={`wearable-source-badge source-${wearable.primaryWearableSource}`}>{sourceLabels[wearable.primaryWearableSource]}</span>
      <dl className="wearable-sync-details">
        <div><dt>最近真实同步</dt><dd>{wearable.latestWearableSyncAt ? <><strong>{relativeTime(wearable.latestWearableSyncAt)}</strong><time dateTime={wearable.latestWearableSyncAt}>{exactTime(wearable.latestWearableSyncAt, data.timezone)}</time></> : "尚未同步"}</dd></div>
        <div><dt>最近真实采样</dt><dd>{wearable.latestWearableRecordedAt ? <time dateTime={wearable.latestWearableRecordedAt}>{exactTime(wearable.latestWearableRecordedAt, data.timezone)}</time> : "尚无真实穿戴样本"}</dd></div>
        <div><dt>真实穿戴样本</dt><dd><strong>{wearable.periodSampleCounts.health_connect + wearable.periodSampleCounts.ble_gatt} 条</strong><small>Health Connect {wearable.periodSampleCounts.health_connect} · BLE {wearable.periodSampleCounts.ble_gatt}</small></dd></div>
        <div><dt>回放测试样本</dt><dd><strong>{wearable.periodSampleCounts.replay_demo} 条</strong><small>不计入真实穿戴同步</small></dd></div>
        <div><dt>最近回放写入</dt><dd>{wearable.latestReplaySeedAt ? <time dateTime={wearable.latestReplaySeedAt}>{exactTime(wearable.latestReplaySeedAt, data.timezone)}</time> : "尚无回放写入"}</dd></div>
        <div><dt>网页 WS 连接</dt><dd>{guest ? "游客预览 · 未连接" : connectionLabels[connection]}</dd></div>
      </dl>
      <p className="wearable-sync-period">样本按采样日统计：{data.from} ~ {data.to}（含首尾日）· {data.timezone}；最近同步时间查询全部历史。</p>
    </> : <p className="wearable-sync-period">尚未返回穿戴同步摘要，请刷新重试。</p>}
    <p className="wearable-sync-boundary">同步时间表示服务端收到真实样本的时间，不代表设备当前在线。WS 状态仅表示此网页与服务端的连接，不是独立 App 的在线状态。</p>
  </section>;
}
