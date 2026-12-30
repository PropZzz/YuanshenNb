import { useEffect, useId, useRef, useState, type FormEvent } from "react";
import * as DialogPrimitive from "@radix-ui/react-dialog";
import { Link, useLocation, useNavigate } from "react-router-dom";
import { Compass, Eye, EyeOff, ShieldCheck, X } from "@/components/ui/reference-icons";
import { apiClient, type ApiComponents } from "@/api/client";
import { unwrap } from "@/api/unwrap";
import { usableSession, useAuthStore } from "@/stores/auth-store";
import { Button } from "@/components/ui/button";
import { SemanticIcon } from "@/components/ui/semantic-icon";
import { InlineError } from "@/components/ui/states";
import { useDialogMotion } from "@/components/ui/use-dialog-motion";
import { LockedWorkbenchBackdrop } from "./locked-backdrop";

function safeReturnPath(from: unknown): string {
  if (typeof from !== "string") return "/focus";
  if (!from.startsWith("/") || from.startsWith("//")) return "/focus";
  if (from.startsWith("/login") || from.startsWith("/register")) return "/focus";
  return from;
}

export interface AuthModalProps {
  open: boolean;
  mode: "login" | "register";
  blocking: boolean;
  onClose?: () => void;
  onModeChange?: (mode: "login" | "register") => void;
  returnFocusTo?: HTMLElement | null;
  beforeSessionChange?: (userId: string) => void;
}

export function AuthModal({ open, mode, blocking, onClose, onModeChange, returnFocusTo, beforeSessionChange }: AuthModalProps) {
  const register = mode === "register";
  const [reset, setReset] = useState(false);
  const [done, setDone] = useState(false);
  const needsCode = register || reset;
  useEffect(() => { setReset(false); setDone(false); }, [mode, open]);
  const guest = useAuthStore(state => state.status === "guest");
  const [visible, setVisible] = useState(false);
  const [pending, setPending] = useState(false);
  const [error, setError] = useState<unknown>(null);
  const [email, setEmail] = useState("");
  const [verificationCode, setCode] = useState("");
  const [sentTo, setSentTo] = useState("");
  const [sending, setSending] = useState(false);
  const [seconds, setSeconds] = useState(0);
  const codeId = useId();
  useEffect(() => {
    if (!seconds) return;
    const timer = window.setTimeout(() => setSeconds(seconds - 1), 1000);
    return () => window.clearTimeout(timer);
  }, [seconds]);
  const [password, setPassword] = useState("");
  const [confirmation, setConfirmation] = useState("");
  const [name, setName] = useState("");
  const authRequest = useRef<AbortController | null>(null);
  const navigate = useNavigate();
  const location = useLocation();

  const passwordId = useId();
  const passwordHintId = useId();
  const confirmId = useId();
  const confirmHintId = useId();

  useEffect(() => {
    setPassword("");
    setConfirmation("");
    setVisible(false);
    setSentTo("");
    setPending(false);
    setSending(false);
    setCode("");
    setError(null);
    return () => { authRequest.current?.abort(); authRequest.current = null; };
  }, [open, mode, reset]);

  function close() {
    if (blocking) return;
    authRequest.current?.abort();
    authRequest.current = null;
    setPending(false);
    onClose?.();
  }

  const { present, setPanel, setScrim } = useDialogMotion({
    open,
    drawer: false,
    edge: "responsive",
    onOpenChange: (next) => {
      if (!next) close();
    },
  });

  const passwordLongEnough = password.length >= 8;
  const passwordsMatch = confirmation.length > 0 && password === confirmation;
  const confirmMismatch = needsCode && confirmation.length > 0 && password !== confirmation;
  const formErrored = Boolean(error);

  async function sendCode() {
    if (pending || seconds || sending || !needsCode) return;
    if (!/^[^@\s]+@[^@\s]+\.[^@\s]+$/.test(email.trim())) {
      setError(new Error("请先填写正确的邮箱"));
      return;
    }
    const controller = new AbortController();
    authRequest.current = controller;
    setSending(true);
    setError(null);
    try {
      const result = await apiClient.POST(reset ? "/api/v1/auth/password-reset-code" : "/api/v1/auth/registration-code", {
        body: { email: email.trim() }, signal: controller.signal,
      });
      if (controller.signal.aborted) return;
      if (result.response.status === 429) throw new Error("发送过于频繁，请稍后重试");
      if (!result.response.ok) throw new Error("验证码发送失败，请检查邮箱或稍后重试");
      const receipt = unwrap(result);
      setCode("");
      setSentTo(email.trim());
      setSeconds(receipt.retryAfterSeconds);
    } catch (e) {
      if (!controller.signal.aborted) setError(e);
    } finally {
      if (authRequest.current === controller) { authRequest.current = null; setSending(false); }
    }
  }

  async function submit(event: FormEvent) {
    event.preventDefault();
    if (pending || sending) return;
    setError(null);
    if (needsCode && password !== confirmation) {
      setError(new Error("两次输入的密码不一致"));
      return;
    }
    setPending(true);
    const controller = new AbortController();
    authRequest.current = controller;
    const originalSession = useAuthStore.getState();
    const isCurrent = () => !controller.signal.aborted && authRequest.current === controller && useAuthStore.getState().sessionEpoch === originalSession.sessionEpoch;
    try {
      if (reset) {
        const result = await apiClient.POST("/api/v1/auth/password-reset", {
          body: { email: email.trim(), verificationCode, newPassword: password },
          signal: controller.signal,
        });
        if (!isCurrent()) return;
        if (result.response.status === 422) throw new Error("验证码错误或已过期，请检查邮箱和验证码");
        unwrap(result);
        setReset(false);
        setDone(true);
        return;
      }
      const credentials: ApiComponents["LoginRequest"] = {
        email: email.trim(),
        password,
        deviceName: "Web 工作台",
      };
      const tokens = register
        ? unwrap(
            await apiClient.POST("/api/v1/auth/register", {
              signal: controller.signal,
              body: {
                ...credentials,
                verificationCode,
                displayName: name.trim(),
                timezone: Intl.DateTimeFormat().resolvedOptions().timeZone,
              },
            }),
          )
        : unwrap(await apiClient.POST("/api/v1/auth/login", { body: credentials, signal: controller.signal }));
      if (!isCurrent()) return;
      if (!usableSession(tokens)) throw new Error("登录信息不完整，请重新登录。");
      beforeSessionChange?.(tokens.user.id);
      useAuthStore.getState().setSession(tokens.accessToken, tokens.user);
      if (!blocking && onClose) {
        onClose();
        return;
      }
      const from = (location.state as { from?: string } | null)?.from;
      navigate(safeReturnPath(from), { replace: true });
    } catch (e) {
      if (isCurrent()) setError(e);
    } finally {
      if (authRequest.current === controller) { authRequest.current = null; setPending(false); }
    }
  }

  const title = reset ? "重置密码" : !blocking ? guest ? "登录正式账号" : "切换账户" : register ? "创建账号" : "登录";
  const subtitle = reset ? "输入注册邮箱，使用邮件中的六位验证码设置新密码。" : !blocking
    ? guest ? "登录或注册后可保存更改并跨设备同步；按 Esc 或点击外部可返回游客预览。" : "按 Esc 或点击外部可返回当前账号。"
    : register
      ? "注册后可在手机和电脑间同步日程。"
      : "登录后查看日程、精力变化和团队会议。";

  return (
    <DialogPrimitive.Root
      open={present}
      onOpenChange={(next) => {
        if (!next) close();
      }}
    >
      <DialogPrimitive.Portal>
        <DialogPrimitive.Overlay ref={setScrim} className="auth-scrim" />
        <DialogPrimitive.Content
          ref={setPanel}
          data-surface="modal"
          className="auth-glass-card"
          onCloseAutoFocus={event => {
            if (!blocking && returnFocusTo?.isConnected) {
              event.preventDefault();
              returnFocusTo.focus({ preventScroll: true });
            }
          }}
          onEscapeKeyDown={(event) => {
            if (blocking) event.preventDefault();
          }}
          onPointerDownOutside={(event) => {
            if (blocking) event.preventDefault();
          }}
          onInteractOutside={(event) => {
            if (blocking) event.preventDefault();
          }}
        >
          <header className="auth-brand">
            <div className="flex items-center gap-3">
              <img src="/brand-logo.png" alt="" width={40} height={40} className="size-10 rounded-xl object-contain" />
              <div>
                <strong>时序智配</strong>
                <span>时间工作台</span>
              </div>
            </div>
            {!blocking && (
              <DialogPrimitive.Close
                type="button"
                className="button button-ghost button-icon auth-close"
                aria-label={guest ? "返回游客预览" : "取消切换账户"}
              >
                <X size={18} />
              </DialogPrimitive.Close>
            )}
          </header>

          <DialogPrimitive.Title className="auth-title">
            {title}
          </DialogPrimitive.Title>
          <DialogPrimitive.Description className="auth-copy">
            {subtitle}
          </DialogPrimitive.Description>

          {reset ? <button type="button" className="button button-ghost" disabled={sending || pending} onClick={() => setReset(false)}>返回登录</button> : <nav className={`auth-tabs ${register ? "is-register" : ""}`} aria-label="账号操作">
            <span className="auth-tab-pill" aria-hidden="true" />
            {onModeChange ? (
              <>
                <button
                  type="button"
                  aria-pressed={!register}
                  onClick={() => {
                    setError(null);
                    onModeChange("login");
                  }}
                >
                  登录
                </button>
                <button
                  type="button"
                  aria-pressed={register}
                  onClick={() => {
                    setError(null);
                    onModeChange("register");
                  }}
                >
                  注册
                </button>
              </>
            ) : (
              <>
                <Link to="/login" state={location.state} aria-current={!register ? "page" : undefined}>
                  登录
                </Link>
                <Link to="/register" state={location.state} aria-current={register ? "page" : undefined}>
                  注册
                </Link>
              </>
            )}
          </nav>}
          {done && <p role="status">密码已重置，请使用新密码登录。</p>}

          <form onSubmit={submit} className="form-stack">
            <fieldset disabled={pending || sending} className="auth-fieldset">
              {register && (
                <label className="field">
                  显示名称
                  <input
                    value={name}
                    onChange={(e) => setName(e.target.value)}
                    required
                    maxLength={64}
                    autoComplete="nickname"
                    placeholder="你希望我们怎样称呼你"
                    aria-invalid={formErrored || undefined}
                  />
                </label>
              )}

              <label className="field">
                邮箱地址
                <input
                  type="email"
                  value={email}
                  onChange={(e) => { setDone(false); setEmail(e.target.value); setCode(""); setError(null); }}
                  required
                  autoComplete="email"
                  placeholder="name@example.com"
                  aria-invalid={formErrored || undefined}
                />
              </label>

              {needsCode && (
                <div className="field">
                  <label htmlFor={codeId}>邮箱验证码</label>
                  <div className="flex items-center gap-2">
                    <input id={codeId} className="min-w-0 flex-1" type="text" inputMode="numeric"
                      value={verificationCode} onChange={(e) => setCode(e.target.value.replace(/[^0-9]/g, "").slice(0, 6))}
                      required pattern="[0-9]{6}" autoComplete="one-time-code" placeholder="6 位数字" />
                    <Button type="button" disabled={sending || seconds > 0} onClick={sendCode}>
                      {sending ? "发送中…" : seconds ? seconds + " 秒后重发" : sentTo && sentTo === email.trim() ? "重新发送" : "发送验证码"}
                    </Button>
                  </div>
                  {sentTo && sentTo === email.trim() && <small role="status">{reset ? "若邮箱已注册，请在 5 分钟内输入重置验证码。" : "验证码已发送，5 分钟内有效，请查看收件箱或垃圾邮件。"}</small>}
                </div>
              )}

              <div className="field">
                <div className="auth-label-row">
                  <label htmlFor={passwordId}>{reset ? "新密码" : "密码"}</label>
                  {!needsCode && <button type="button" className="text-sm font-medium hover:underline" onClick={() => { setDone(false); setReset(true); }}>忘记密码？</button>}
                  {password.length > 0 && (
                    <span
                      id={passwordHintId}
                      className={`auth-field-hint ${passwordLongEnough ? "is-ok" : "is-warn"}`}
                    >
                      {passwordLongEnough ? "满足 8 位安全要求" : `还差 ${8 - password.length} 位字符`}
                    </span>
                  )}
                </div>
                <div className="relative">
                  <input
                    id={passwordId}
                    type={visible ? "text" : "password"}
                    value={password}
                    onChange={(e) => setPassword(e.target.value)}
                    minLength={8}
                    maxLength={128}
                    required
                    autoComplete={needsCode ? "new-password" : "current-password"}
                    placeholder="至少 8 位字符"
                    className="pr-12!"
                    aria-invalid={formErrored || (password.length > 0 && !passwordLongEnough) || undefined}
                    aria-describedby={password.length > 0 ? passwordHintId : undefined}
                  />
                  <button
                    className="absolute right-1 top-1 button button-ghost button-icon"
                    type="button"
                    onClick={() => setVisible((v) => !v)}
                    aria-label={visible ? "隐藏密码" : "显示密码"}
                  >
                    {visible ? <EyeOff size={17} /> : <Eye size={17} />}
                  </button>
                </div>
              </div>

              {needsCode && (
                <div className="field">
                  <div className="auth-label-row">
                    <label htmlFor={confirmId}>确认密码</label>
                    {confirmation.length > 0 && (
                      <span
                        id={confirmHintId}
                        className={`auth-field-hint ${passwordsMatch ? "is-ok" : "is-err"}`}
                      >
                        {passwordsMatch ? "两次输入一致" : "与上方密码尚未匹配"}
                      </span>
                    )}
                  </div>
                  <input
                    id={confirmId}
                    type="password"
                    value={confirmation}
                    onChange={(event) => setConfirmation(event.target.value)}
                    minLength={8}
                    maxLength={128}
                    required
                    autoComplete="new-password"
                    placeholder="再次输入密码"
                    aria-invalid={formErrored || confirmMismatch || undefined}
                    aria-describedby={confirmation.length > 0 ? confirmHintId : undefined}
                  />
                </div>
              )}

              <InlineError error={error} />

              <Button
                type="submit"
                variant="secondary"
                pending={pending}
                className="w-full min-h-12 text-sm!"
                aria-label={reset ? "重置密码" : register ? "创建账号并开始使用" : "登录并进入工作台"}
              >
                <SemanticIcon name="login" />
                {reset ? "重置密码" : register ? "创建账号" : "登录并进入工作台"}
              </Button>
            </fieldset>
          </form>

          {blocking && (
            <div className="auth-guest-entry">
              <Button
                type="button"
                variant="outline"
                className="auth-guest-button"
                aria-label="以游客身份预览"
                disabled={pending}
                onClick={() => {
                  const from = (location.state as { from?: string } | null)?.from;
                  useAuthStore.getState().enterGuestPreview();
                  navigate(safeReturnPath(from), { replace: true });
                }}
              >
                <Compass size={18} aria-hidden="true" />
                <span><strong>以游客身份预览</strong><small>示例数据只读，随手记仅存本机</small></span>
              </Button>
            </div>
          )}

          <footer className="auth-footer">
            <ShieldCheck size={14} aria-hidden="true" />
            <span>加密会话保护 · 生理与穿戴数据默认仅本人可见</span>
          </footer>
        </DialogPrimitive.Content>
      </DialogPrimitive.Portal>
    </DialogPrimitive.Root>
  );
}

/** Standalone wrapper for isolated unit tests (`auth-page.test.tsx`). */
export function AuthPage({ mode }: { mode: "login" | "register" }) {
  return (
    <main className="auth-canvas">
      <LockedWorkbenchBackdrop />
      <AuthModal open mode={mode} blocking />
    </main>
  );
}
