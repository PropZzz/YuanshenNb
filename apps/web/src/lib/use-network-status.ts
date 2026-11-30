import { useEffect, useState } from "react";
import { useQueryClient } from "@tanstack/react-query";
import { useToast } from "@/components/ui/toast";

export function useNetworkStatus(enabled = true) {
  const [online, setOnline] = useState(() => navigator.onLine);
  const cache = useQueryClient(), { push } = useToast();
  useEffect(() => {
    let previous = navigator.onLine;
    setOnline(previous);
    function update() {
      const current = navigator.onLine;
      setOnline(current);
      if (current && !previous && enabled) {
        void cache.invalidateQueries();
        push({ title: "网络已恢复，正在同步", tone: "success" });
      }
      previous = current;
    }
    window.addEventListener("online", update);
    window.addEventListener("offline", update);
    return () => { window.removeEventListener("online", update); window.removeEventListener("offline", update); };
  }, [cache, push, enabled]);
  return online;
}
