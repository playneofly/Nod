# راهنمای امضای ثابت APK نُد با GitHub Secrets

برای اینکه نسخه‌های جدید **نُد** بدون نیاز به حذف نسخه قبلی روی گوشی نصب (Update) شوند و تمام کانفیگ‌ها و حافظه اپراتورها حفظ شود، باید یک **Keystore ثابت** بسازید و آن را در **GitHub Secrets** ثبت کنید.

> **هشدار مهم:** فایل `nod-release.jks` و رمزهای آن را در یک جای امن (مثل پسورد منیجر آفلاین) ذخیره کنید. اگر این فایل را از دست بدهید، دیگر نمی‌توانید آپدیت‌ها را روی نسخه قبلی نصب کنید. هرگز این فایل را داخل مخزن Git commit نکنید.

---

## گام ۱: ساخت فایل Keystore

یک ترمینال باز کنید و دستور زیر را اجرا کنید (JDK 17 یا 21 باید نصب باشد):

```bash
keytool -genkeypair -v \
  -keystore nod-release.jks \
  -storetype PKCS12 \
  -keyalg RSA \
  -keysize 2048 \
  -validity 10000 \
  -alias nod-key
```

هنگام اجرا:
- یک **رمز قوی** برای `keystore` وارد کنید (این همان `KEYSTORE_PASSWORD` است).
- اگر از شما رمز جداگانه برای کلید خواست (`KEY_PASSWORD`)، می‌توانید همان رمز یا یک رمز جدید وارد کنید.
- اطلاعات `CN` / `O` دلخواه هستند (مثلاً `Nod Personal`).

---

## گام ۲: تبدیل Keystore به Base64 (تک‌خطی)

بسته به سیستم‌عامل خود یکی از دستورات زیر را اجرا کنید:

### لینوکس (GNU coreutils)
```bash
base64 -w 0 nod-release.jks > nod-release.b64
```

### macOS
```bash
base64 -i nod-release.jks | tr -d '\n' > nod-release.b64
```

### ویندوز (PowerShell)
```powershell
[Convert]::ToBase64String([IO.File]::ReadAllBytes("nod-release.jks")) | Set-Content -NoNewline nod-release.b64
```

---

## گام ۳: ثبت ۴ Secret در مخزن GitHub

1. در صفحه مخزن GitHub خود به مسیر زیر بروید:
   **Settings → Secrets and variables → Actions → New repository secret**
2. دقیقاً این ۴ Secret را با همین نام‌ها ایجاد کنید:

| نام Secret | مقدار |
| --- | --- |
| `KEYSTORE_BASE64` | کل متن تک‌خطی داخل فایل `nod-release.b64` |
| `KEYSTORE_PASSWORD` | رمزی که برای فایل `nod-release.jks` انتخاب کردید |
| `KEY_ALIAS` | نام مستعار کلید (در مثال بالا: `nod-key`) |
| `KEY_PASSWORD` | رمز کلید (در فرمت PKCS12 معمولاً همان `KEYSTORE_PASSWORD` است) |

3. پس از ثبت Secretها، فایل موقت `nod-release.b64` را حذف کنید و فایل اصلی `nod-release.jks` را در محل امن پشتیبان‌گیری کنید.

---

## گام ۴: بررسی امضای ثابت در خروجی GitHub Actions

1. به تب **Actions** در GitHub بروید و ورک‌فلوی **Build Nod APK** را اجرا کنید (`Run workflow`).
2. در مرحله **Apply stable signing from GitHub Secrets** باید دو خط مشابه زیر ببینید:
   - `Verifies`
   - `Signer #1 certificate SHA-256 digest: ...`
3. آرتیفکت **`nod-release-apk`** (یا `nod-debug-apk`) را دانلود کنید. در تمام بیلدهای بعدی، مقدار **SHA-256** دقیقاً یکسان می‌ماند و APK جدید بدون حذف نسخه قبلی روی گوشی نصب می‌شود.

> نکته: اگر قبلاً نسخه امضاشده با کلید موقت را نصب کرده بودید، فقط **یک‌بار** آن را حذف و نسخه امضاشده با کلید ثابت را نصب کنید. از آن پس تمام آپدیت‌ها مستقیماً جایگزین می‌شوند.
