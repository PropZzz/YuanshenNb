import { useCallback, useEffect, useLayoutEffect, useRef } from 'react';
import { useLocation, useNavigate } from 'react-router-dom';

export function useRouteMotion() {
  const location = useLocation(), navigate = useNavigate();
  const surfaceRef = useRef<HTMLDivElement>(null), previousPath = useRef(location.pathname);
  const entrance = useRef<Animation | null>(null);

  const go = useCallback((to: string) => {
    // Native view transitions freeze document rendering while lazy routes commit.
    // Navigate immediately; animate only the committed content, outside the fixed navigation.
    navigate(to);
  }, [navigate]);

  useLayoutEffect(() => {
    const surface = surfaceRef.current;
    if (!surface) return;
    if (previousPath.current === location.pathname) {
      if (!entrance.current) surface.dataset.motionState = 'open';
      return;
    }
    previousPath.current = location.pathname;
    const interrupted = !!entrance.current;
    const liveOpacity = interrupted ? getComputedStyle(surface).opacity : '.65';
    const liveTransform = interrupted ? getComputedStyle(surface).transform : 'translate3d(0,8px,0)';
    entrance.current?.cancel(); entrance.current = null;
    surface.style.removeProperty('will-change');
    if (window.matchMedia?.('(prefers-reduced-motion: reduce)').matches || typeof surface.animate !== 'function') { surface.dataset.motionState = 'open'; return; }
    surface.dataset.motionState = 'opening'; surface.style.willChange = 'opacity,transform';
    const animation = surface.animate([
      { opacity: liveOpacity, transform: liveTransform },
      { opacity: '1', transform: 'none' },
    ], { duration: 180, easing: 'cubic-bezier(.2,0,0,1)' });
    entrance.current = animation;
    void animation.finished.catch(() => {}).then(() => {
      if (entrance.current !== animation) return;
      animation.cancel(); entrance.current = null;
      surface.style.removeProperty('will-change'); surface.dataset.motionState = 'open';
    });
  }, [location.pathname, location.key]);

  useEffect(() => {
    const media = window.matchMedia?.('(prefers-reduced-motion: reduce)');
    const reduce = () => {
      if (!media?.matches) return;
      entrance.current?.finish();
    };
    media?.addEventListener?.('change', reduce);
    return () => {
      media?.removeEventListener?.('change', reduce);
      entrance.current?.cancel(); entrance.current = null;
    };
  }, []);
  return { surfaceRef, go };
}
