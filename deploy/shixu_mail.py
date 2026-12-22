import getpass, json, os, re, smtplib, ssl, sys, tempfile, warnings
from pathlib import Path
from email.message import EmailMessage
from email.utils import formatdate, make_msgid

CONFIG = Path("/etc/shixu-mail/smtp.json")

def check(ok, reason):
    if not ok:
        raise SystemExit(reason)

def smtp(account, password, message=None):
    with smtplib.SMTP_SSL("smtp.qq.com", 465, timeout=8, context=ssl.create_default_context()) as client:
        client.ehlo()
        client.user, client.password = account, password
        client.auth("LOGIN", client.auth_login, initial_response_ok=False)
        if message is not None:
            client.send_message(message)

def setup():
    check(os.geteuid() == 0 and sys.stdin.isatty(), "Use an interactive root terminal")
    check(not CONFIG.exists(), "Existing config preserved")
    account = input("QQ email: ").strip().lower()
    check(re.fullmatch(r"[a-z0-9_.+-]+@qq[.]com", account), "Invalid QQ address")
    warnings.simplefilter("error", getpass.GetPassWarning)
    password = getpass.getpass("QQ SMTP authorization code (hidden): ").strip()
    check(password and password.isascii() and password.isalnum(), "Invalid code format")
    smtp(account, password)
    os.umask(0o077)
    CONFIG.parent.mkdir(mode=0o700, exist_ok=True)
    st = CONFIG.parent.lstat()
    check(not CONFIG.parent.is_symlink() and st.st_uid == 0 and not st.st_mode & 0o077, "Check config directory permissions")
    with tempfile.NamedTemporaryFile(mode="w",dir=CONFIG.parent) as f:
        json.dump([account,password],f)
        f.flush()
        os.fsync(f.fileno())
        os.link(f.name,CONFIG)
    print("SMTP LOGIN OK - CONFIG SAVED")

def send(raw):
    payload = json.loads(raw)
    check(isinstance(payload,list) and (len(payload)==2 or payload[2:]==["reset"] and len(payload)==3),"Invalid purpose")
    to, code = payload[:2]
    purpose = "重置密码" if len(payload)==3 else "注册"
    check(isinstance(to,str) and len(to)<=254 and re.fullmatch(r"[^@\s,;<>:()\"\\]+@(?:[a-zA-Z0-9-]+\.)+[a-zA-Z0-9-]+",to) and to.isascii() and to.isprintable(), "Invalid recipient")
    check(isinstance(code,str) and re.fullmatch("[0-9]{6}",code), "Invalid code")
    account,password = json.loads(CONFIG.read_text())
    msg = EmailMessage()
    msg["From"],msg["To"] = account,to
    check(len(msg["To"].addresses)==1 and msg["To"].addresses[0].addr_spec==to,"Invalid recipient")
    msg["Date"],msg["Message-ID"]=formatdate(localtime=True),make_msgid(domain="qq.com")
    msg["Subject"]="时序智配 · "+purpose+"验证码"
    msg.set_content("你的"+purpose+"验证码是 "+code+"，5 分钟内有效。请勿转发或告诉他人。如非本人操作，请忽略此邮件。")
    smtp(account,password,msg)
    print("ACCEPTED")

if __name__=="__main__":
    try:
        if sys.argv[1:]==["setup"]:
            setup()
        elif sys.argv[1:]==["send"]:
            send(sys.stdin.buffer.read(1024))
        else:
            raise SystemExit("Expected setup or send")
    except smtplib.SMTPResponseException as exc:
        sys.exit("SMTP failed: "+str(exc.smtp_code))
    except Exception as exc:
        sys.exit("Failed: "+type(exc).__name__)
