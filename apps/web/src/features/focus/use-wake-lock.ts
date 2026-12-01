import { useEffect } from "react";

async function release(sentinel: WakeLockSentinel | undefined) {
  try { await sentinel?.release(); } catch { /* Wake locks are an optional browser capability. */ }
}

export function useWakeLock(active: boolean) {
  useEffect(() => {
    const wakeLock = navigator.wakeLock;
    if (!active || typeof wakeLock?.request !== "function") return;
    let disposed = false, pending = false, reacquireRequested = false;
    let sentinel: WakeLockSentinel | undefined;
    async function acquire() {
      if (disposed || pending || document.visibilityState !== "visible" || (sentinel && !sentinel.released)) return;
      pending = true;
      try {
        const acquired = await wakeLock.request("screen");
        if (disposed || document.visibilityState !== "visible") void release(acquired);
        else sentinel = acquired;
      } catch { /* Denied requests should not interrupt focus. */ }
      finally {
        pending = false;
        const reacquire = reacquireRequested; reacquireRequested = false;
        if (reacquire) void acquire();
      }
    }
    function visibilityChanged() {
      if (document.visibilityState === "visible") {
        if (pending) reacquireRequested = true;
        else void acquire();
      } else {
        reacquireRequested = false;
        const previous = sentinel; sentinel = undefined; void release(previous);
      }
    }
    void acquire();
    document.addEventListener("visibilitychange", visibilityChanged);
    return () => {
      disposed = true;
      document.removeEventListener("visibilitychange", visibilityChanged);
      void release(sentinel); sentinel = undefined;
    };
  }, [active]);
}
