# مدیر فروشگاه (AI Shop Manager)

اپ اندروید فارسی (RTL) برای مدیریت فروشگاه ووکامرس، همراه با یک Harness دستیار داخلی.

- **Kotlin + Jetpack Compose**، `minSdk 26`، UI فارسی/راست‌به‌چپ با فونت وزیرمتن.
- **فرم‌ها و دکمه‌ها** مستقیماً با WooCommerce REST کار می‌کنند؛ خطای سرویس مدل، فروشگاه را از کار نمی‌اندازد.
- **دستیار (Agent)** از طریق Tool Registry محدود به ابزارهای فروشگاه دسترسی دارد؛ هر ابزار سطح ریسک دارد و ابزار حساس بدون تأیید صریح اجرا نمی‌شود.
- **کلیدها** فقط در Android Keystore (EncryptedSharedPreferences) ذخیره می‌شوند؛ هیچ Secretی در سورس/APK/Log نیست.
- **MCP**: تنظیمات اتصال در اپ؛ ابزارهای سرورهای MCP با سیاست ASK اجرا می‌شوند.

## وضعیت نسخه ۰.۱ (MVP)

| بخش | وضعیت |
|---|---|
| داشبورد، محصولات، استعلام SKU (REST مستقیم) | ✅ |
| تنظیمات فروشگاه/Provider/MCP + تست اتصال | ✅ |
| چت Agent با Provider سازگار OpenAI (استریم + Tool Call) | ✅ |
| تأیید انسانی برای ابزارهای حساس (High/Critical) | ✅ |
| گزارش رویدادها (Audit) | ✅ |
| MCP Client واقعی (اتصال و فراخوانی ابزار) | ⏳ فاز بعد |
| ویرایش محصول/موجودی/سفارش با تأیید | ⏳ فاز بعد |

## ساخت

بیلد روی GitHub Actions انجام می‌شود (`.github/workflows/android.yml`): تست‌های واحد + APK دیباگ/ریلیز، و انتشار APK ریلیز در Releases برای نصب روی گوشی.

محلی (با Android SDK):
```bash
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

## معماری

```
app/src/main/kotlin/ir/shopmanager/
  core/common      Outcome/AppError، قالب‌بندی فارسی و شمسی
  core/model       مدل‌های محصول/سفارش/فروش
  data/woo         WooCommerce REST (OkHttp، بدون Secret ثابت)
  data/local       DataStore تنظیمات + Room (Audit)
  data/secure      SecretStore روی Android Keystore
  agent            Provider OpenAI-compatible، Tools، ToolExecutor (Approval)، AgentLoop
  feature/*        داشبورد، محصولات، موجودی، چت، تنظیمات
  nav, ui          Navigation Drawer و تم Compose
```

## امنیت

- `usesCleartextTraffic=false` و آدرس فروشگاه/Provider فقط HTTPS.
- Backup اپ خاموش است تا Secretها و دیتابیس خارج نشوند.
- تأیید ابزار به هش آرگومان‌های همان فراخوانی گره خورده است (ضد تغییر بین تأیید و اجرا).
- خروجی ابزارها داده نامعتبر تلقی می‌شود، نه دستور؛ مدل مرجع مجوز نیست.

## مستندات معماری

- [ARCHITECTURE.md](ARCHITECTURE.md) — ساختار لایه‌ها و جهت وابستگی‌ها
- [ARCHITECTURE_AUDIT.md](ARCHITECTURE_AUDIT.md) — اندازه‌گیری‌های واقعی کد و وابستگی بسته‌ها
- [MODULE_SDK.md](MODULE_SDK.md) / [PLUGIN_SDK.md](PLUGIN_SDK.md) — چرخهٔ عمر ماژول و افزونه
- [PROVIDER_SDK.md](PROVIDER_SDK.md) / [GATEWAY_ADAPTER_SDK.md](GATEWAY_ADAPTER_SDK.md) — ارائه‌دهندهٔ مدل و درگاه پیام‌رسان
- [AGENT_DEVELOPMENT_WORKFLOW.md](AGENT_DEVELOPMENT_WORKFLOW.md) — ابزارهای عامل و چرخهٔ توسعه
- [SECURITY.md](SECURITY.md) — مدل امنیتی و محدودیت‌ها
- [IMPLEMENTATION_REPORT.md](IMPLEMENTATION_REPORT.md) — چه چیزی ساخته و چه چیزی تأیید شد

## مجوز

کد اپ: مالکیت خصوصی (فعلاً). فونت وزیرمتن: SIL OFL 1.1 (`app/src/main/assets/licenses/`).
