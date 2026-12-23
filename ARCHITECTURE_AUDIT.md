# ARCHITECTURE_AUDIT.md

بررسی واقعی سورس: مخزن `leverpol9797/ai-shop-manager`، شاخهٔ `main`. همهٔ اندازه‌ها از خود فایل‌ها شمرده شده‌اند (بدون حدس).

## ۱. اندازه و ساختار فعلی

| بخش | فایل | خط |
|---|---|---|
| `agent/` | ۵۶ | ۹٬۱۵۳ |
| `feature/` | ۳۶ | ۱۰٬۵۴۴ |
| `data/` | ۱۲ | ۳٬۰۴۷ |
| `ui/` | ۹ | ۷۰۱ |
| `nav/` | ۱ | ۱۸۹ |
| `core/` | ۴ | ۲۷۷ |
| **جمع** | **~۱۲۰** | **~۲۴٬۰۷۴** |

یک ماژول Gradle تنهاست: `:app` (`settings.gradle.kts` فقط `include(":app")` و `includeBuild("third_party/kmp-agent-runtime")`). هیچ مرز ماژولی در سطح Gradle وجود ندارد؛ مرزها فقط با پکیج و قرارداد کلاس‌ها بیان شده‌اند.

## ۲. وابستگی‌های واقعی (شمارش import)

- `feature → agent/data`: **۱۱۷** import (بیشترین اتصال؛ UI تقریباً به همهٔ بخش‌های agent وابسته است).
- `agent → data`: **۲۶** import (مثلاً `ShopDatabase`, `SettingsRepository`, `AttachmentStore`).
- `data → agent`: **۴** import (نقض جهت: `McpServerRepository → agent.mcp`، `ProviderProfileRepository → agent.OpenAiCompatibleClient`).
- `agent → core`: **۴۴** import.
- `agent → feature`: **۰** (خوب: لایهٔ agent به UI وابسته نیست).

نتیجه: جهت اصلی درست است (`feature → agent → data/core`)، ولی سه نقض واقعی وجود دارد: `data → agent` (چرخهٔ پکیجی)، وابستگی مستقیم `agent` به `AppContainer` (در `Tools.kt` امضای `buildAgentTools` خودِ `AppContainer` را می‌گیرد)، و Android در همه‌جا (حتی `AppLogger` به `android.util.Log`).

## ۳. معماری فعلی چطور کار می‌کند؟

1. **Composition root**: `ShopApp` یک `AppContainer` دستی می‌سازد (`ShopApp.kt:47`) که `SecretStore`, `SettingsRepository`, `ShopDatabase` (Room v6), `AppLogger`, `ToolRegistry`, `PluginRegistry`, `SkillCatalog`, `AttachmentStore`, `SessionStore`, `ProviderProfileRepository`, `McpServerRepository` را تنبل می‌سازد.
2. **UI**: `ShopNavHost` (۱۸۹ خط) صفحه‌ها را در کشو وصل می‌کند؛ هر `feature/*` یک `Screen` + `ViewModel` دارد و ViewModelها از `AppContainer` تغذیه می‌شوند.
3. **Agent**: `ChatViewModel` (۱٬۲۰۹ خط، بزرگ‌ترین فایل پروژه) نوبت‌ها را می‌سازد، ابزارها را با `buildAgentTools` جمع می‌کند و به `KmpAgentRuntime` (۸۸۹ خط) می‌دهد.
4. **Runtime**: آداپتر `KmpAgentRuntime` روی engine و `agent-kit` (KMP Agent Runtime متن‌باز، commit پین‌شده) کار می‌کند؛ نوبت‌ها، جلسه‌ها، تأییدها و ابزارها را پل می‌زند.
5. **Tool Registry**: `ToolRegistry` (`agent/registry`) با مالکیت بر اساس `manifest.source` و `HookChain`؛ ابزارهای پلاگین‌ها در آن ثبت و در `buildAgentTools` (`Tools.kt:401`) به ایجنت داده می‌شوند.
6. **Approval**: `ApprovalManager` (پکیج `agent/approval`) صف و grantهای هر گفتگو را نگه می‌دارد؛ `ChatViewModel` در نقش `ApprovalGate` آن را به runtime می‌دهد. ریسک هر ابزار (`RiskLevel`) تعیین می‌کند تأیید لازم است یا نه.
7. **Logging/Audit**: `AppLogger` (Android `Log` + جدول `app_log` در Room) و `AuditRecorder`/`DaoAuditRecorder` (جدول `audit`). ایجنت فقط `audit.recent` را دارد؛ به `app_log` دسترسی ندارد.
8. **WooCommerce**: `WooRestClient` (خواندن) و `WooWriteClient` (نوشتن با precondition و read-back) پشت اینترفیس‌های `WooStore`/`WooStoreWriter`؛ ابزارهای `ShopTools`, `OrderTools`, `CustomerTools`, `WooWriteTools` این‌ها را به ایجنت می‌دهند.
9. **Provider**: `OpenAiCompatibleClient` (OpenAI-compatible، چندکی، رله، چرخش کلید `KeyRotator`)؛ `ProviderProfileRepository` پروفایل‌ها را در Room/Keystore نگه می‌دارد؛ runtime از `ProviderProfileRepository` و تنظیمات تغذیه می‌شود.
10. **MCP**: `McpClient` (Streamable HTTP) + `McpAgentTools`؛ سرورها در Room ثبت می‌شوند و ابزارها در شروع هر نوبت به ایجنت اضافه می‌شوند.
11. **Session**: `SessionStore` + جداول `agent_session`/`agent_message`؛ هر گفتگو runtime خودش را در `agent-runtime/<sessionId>` دارد.
12. **Persistence/Settings**: Room v6 (مهاجرت‌های 1→6) و DataStore (`SettingsRepository`).
13. **Execution خارجی**: `ShellTool`/`WorkspaceTools` (در sandbox فضای کاری، فقط پروفایل Developer)، `webfetch`, `project.build/test` (که به ایجنت وصل **نیست**).

## ۴. چه چیزهایی به‌راحتی به ماژول مستقل قابل استخراج‌اند؟

| بخش | آمادگی | مانع |
|---|---|---|
| `WooCommerce` (`data/woo` + ابزارهایش) | بالا | ابزارها در `Tools.kt` مشترک‌اند؛ `AppContainer.wooStore()` مستقیم به آن‌ها وابسته است |
| `Provider` (`ProviderClient`, `ProviderProfileRepository`, `ProviderErrors`, `ProviderHealth`) | متوسط تا بالا | `ProviderProfileRepository` به `agent.OpenAiCompatibleClient` وابسته است (جهت معکوس) |
| `MCP` | متوسط | `McpServerRepository` (data) به `agent.mcp` وابسته است |
| `Logging` | متوسط | `AppLogger` Android-bound است و در `core/common` نشسته |
| `Plugin` (سیستم فعلی) | متوسط | پلاگین‌ها Kotlin کامپایل‌شده‌اند، نه runtime پویا |
| `Skills` | بالا | فایل‌محور و مستقل |
| `Gateway` | ندارد | وجود ندارد، از صفر |
| `Server (VPS)` | ندارد | وجود ندارد؛ همه‌چیز Android است |

## ۵. چه مشکلاتی مانع توسعهٔ پویا هستند؟

1. **یک ماژول Gradle**: هیچ مرز کامپایل‌ای نیست؛ یک فایل خراب همه را می‌خواباند.
2. **`ChatViewModel` غول (۱٬۲۰۹ خط)**: نوبت‌ها، UI، runtime، approvals و persistence در یک کلاس.
3. **`Tools.kt` به `AppContainer` وابسته**: هستهٔ ابزارها به composition root اپ چسبیده (نه به قرارداد).
4. **`data → agent`**: چرخهٔ پکیجی که استخراج core/providers را سخت می‌کند.
5. **Android در همه‌جا**: حتی `AppLogger`؛ اجرای core روی VPS بدون JVM/Android جداکننده ممکن نیست.
6. **پلاگین استاتیک**: `Plugin` یک interface Kotlin است که فقط با کامپایل APK تغییر می‌کند؛ هیچ runtime اسکریپتی (QuickJS/GraalJS/WebView) در پروژه نیست.
7. **دسترسی ایجنت به لاگ اپ**: فقط `audit.recent`؛ `logs.*` وجود ندارد.
8. **`project.build/test` وصل نیست**: `BuildTools` نوشته شده اما در `Tools.kt` ثبت نشده. `DevTools` فقط برای پروفایل Developer ساخته می‌شود و ابزارهای `shell` هم فقط با `terminalEnabled`.
9. **گیتوی و سرور**: هیچ `MessagingAdapter`، webhook، HTTP server یا WebSocket وجود ندارد.
10. **حالت سرور**: هیچ API مشترک یا لایهٔ انتقالی بین Android و VPS نیست.

## ۶. چه چیزهایی باید بازنویسی شوند؟

- مرز ماژول‌ها: از یک `:app` به ماژول‌های Gradle (حداقل `core`, `providers`, `integrations/woocommerce`, `plugins`, `gateway`, `server`).
- `ChatViewModel`: جدا کردن «مدیریت نوبت» از UI.
- `Tools.kt`: جدا کردن ابزارهای هر دامنه به ماژول خودش و تزریق قرارداد به‌جای `AppContainer`.
- `AppLogger`: جداسازی interface از پیاده‌سازی Android و افزودن لاگ ساختاریافته (`moduleId`, `sessionId`, `taskId`, `errorCode`, `traceId`).
- `Plugin`: افزودن runtime پویا (اسکریپت) در کنار پلاگین‌های native.
- `data → agent`: حذف چرخه.

## ۷. چه چیزهایی باید حفظ شوند؟

- `KmpAgentRuntime` و `AgentRuntimePort` (موتور فعلی؛ در استخراج، قرارداد پورت می‌ماند).
- `ApprovalManager` و سیاست ریسک ابزار.
- `WooRestClient`/`WooWriteClient` با precondition و read-back.
- `ToolRegistry` با مالکیت ابزار و `HookChain`.
- `SessionStore` و جداول Room (مهاجرت‌ها).
- `KeyRotator`، رله و پروفایل‌های چندکی.
- MCP client موجود.
- همهٔ صفحه‌های UI فعلی و ناوبری.

## ۸. چگونه بدون خرابی منتقل کنیم؟

1. **صفر-ریسک اول**: حذف چرخهٔ `data → agent` و تزریق قرارداد در `Tools.kt` (بدون تغییر رفتار).
2. **بعد**: سنتز مرزهای پکیجی با `core-api` (اینترفیس‌های خالص بدون Android) و انتقال logging.
3. **سپس**: ماژول‌های Gradle یکی‌یکی با حفظ تست‌ها (Woo، Provider، Plugin).
4. **Runtime پویا**: اضافه‌کردن runtime اسکریپت به‌صورت لایهٔ جدید روی `Plugin` موجود، نه جایگزینی آن.
5. **گیتوی/سرور**: ساخت روی `core-api` مشترک تا Android و JVM هر دو بتوانند استفاده کنند.

هر مرحله باید با بیلد CI و تست‌های موجود تأیید شود.

## ۹. محدودیت‌های واقعی که باید صادقانه گزارش شوند

- بیلد Android در این محیط نیست؛ فقط CI می‌تواند `assembleDebug` را اجرا کند (تست‌های JVM محلی با kotlinc اجرا می‌شوند).
- تصویر و Compose محلی کامپایل نمی‌شوند بدون SDK؛ KMP runtime هم کلون‌نشده است مگر در CI.
- اجرای plugin JavaScript روی Android به runtime نیاز دارد (QuickJS JNI یا WebView)؛ انتخاب در Phase 4 با شواهد واقعی انجام می‌شود.
- Android بدون root اجازهٔ مشاهدهٔ CPU/RAM سیستم را فقط از طریق APIهای محدود (`ActivityManager`, `StatFs`) می‌دهد؛ چیز بیشتری از دسترس نیست.
- MCP server اجرای خارجی روی Android به runtime مناسب نیاز دارد؛ در پیاده‌سازی محدودیت ثبت می‌شود.
