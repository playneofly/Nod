# Nod

پلتفرم اتصال هوشمند و خودکار اندروید (`Kotlin`، `Jetpack Compose`، `Material 3`، `minSdk 26`، `compileSdk 36`) با نام برند انگلیسی **`Nod`** و رابط کاربری **فارسی راست‌به‌چپ (RTL)** و تم تیره اختصاصی (`#080D14`، `#121A28`، `#19D6AC`، `#4F9CF9`).

## معماری و قابلیت‌های اصلی
- **اتوماسیون کامل:** `INSTALL -> OPEN -> AUTOMATIC DISCOVERY -> AUTOMATIC TESTING -> AUTOMATIC SELECTION -> CONNECT`.
- **`NodDiscoveryEngine`:** همگام‌سازی خودکار منابع با کش رمزنگاری‌شده (`AES-256-GCM` در Android Keystore)، پشتیبانی از `ETag`/`If-Modified-Since`، پاک‌سازی ورودی‌های منقضی‌شده و اعتبارسنجی پروتکل‌ها.
- **`ServerEvaluationEngine`:** امتیازدهی شفاف `0..100` و طبقه‌بندی ۷ سطحی (`عالی`، `خوب`، `متوسط`، `ناپایدار`، `آفلاین`، `پشتیبانی‌نشده`، `نیازمند احراز هویت`).
- **`EndpointIntelligence`:** حذف تکراری‌های استاندارد، شناسایی انقضا، رتبه‌بندی هوشمند و استخراج محافظه‌کارانه منطقه فقط از متادیتای صریح.
- **`EngineCapabilityRegistry`:** گزارش صادقانه وضعیت واقعی هر موتور (`CONNECTED`، `CONNECTING`، `READY`، `INSTALLED`، `UNSUPPORTED`).
- **همگام‌سازی پس‌زمینه:** `WorkManager` (`NodSyncWorker` / `NodWorkScheduler`) با رعایت شرایط شبکه و باتری.
- **۹ صفحه کامل:** خانه، سرورها، منابع، تنظیمات، جزئیات اتصال، مدیریت موتورهای شبکه، عیب‌یابی و تست دسترسی، تاریخچه اتصال‌ها، و درباره Nod (همراه با صفحه شروع/اسپلش انیمیشنی).
- **راستی‌آزمایی واقعی:** وضعیت «متصل» **فقط** پس از گذر موفق بررسی HTTP 204 از داخل تونل فعال نمایش داده می‌شود.

## موتورها و وابستگی‌های خارجی
| موتور | وضعیت | توضیح |
|---|---|---|
| **Xray-core** (`2dust/AndroidLibXrayLite`) | آماده در CI | فایل `app/libs/libv2ray.aar` در GitHub Actions دریافت و بررسی می‌شود. |
| **tun2socks** (`heiher/hev-socks5-tunnel`) | آماده در CI | فایل `app/libs/hev-socks5-tunnel.aar` در GitHub Actions دریافت و بررسی می‌شود. |
| **Cloudflare WARP** | پیاده‌سازی‌شده | تولید کلید X25519 و ثبت‌نام رسمی؛ اجرا از طریق هسته Xray. |
| **Psiphon** (GPL-3.0) | `UNSUPPORTED_BY_CORE` | هسته `psiphon-tunnel-core` AAR در بیلد پیش‌فرض گنجانده نشده است. |
| **Tor** (`tor-android` + `IPtProxy`) | `UNSUPPORTED_BY_CORE` | کتابخانه‌های Tor/PT در بیلد پیش‌فرض گنجانده نشده‌اند. |
| **DNS Tunnel** (`libdnstt.so`) | `UNSUPPORTED_BY_CORE` (Opt-In) | پیش‌فرض خاموش؛ نیازمند باینری بومی و دامنه/ریزولور اختصاصی است. |

## ساخت APK (عدم وجود اتصال جعلی)
در صورت نبود فایل‌های زیر، بیلد Gradle با خطای شفاف (`:app:verifyNativeLibraries`) متوقف می‌شود:
- `app/libs/libv2ray.aar`
- `app/libs/hev-socks5-tunnel.aar`

ورک‌فلوی `.github/workflows/build-apk.yml` فایل‌های رسمی `.aar` را دریافت، تست‌های واحد را اجرا، APKها را می‌سازد، ساختار `AndroidManifest.xml` / `classes.dex` / `libgojni.so` / `libhev-socks5-tunnel.so` را راستی‌آزمایی و در صورت تنظیم GitHub Secrets امضای ثابت را اعمال می‌کند (`docs/SIGNING_FA.md`).

## حریم خصوصی
بدون آنالیتیکس، بدون تبلیغات، بدون گزارش‌دهی کرش و بدون ارسال لاگ یا تاریخچه بازدید به هیچ سروری.
