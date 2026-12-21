# سند طرح کوتاه — AI Shop Manager (اندروید)

**تاریخ:** ۱۴۰۵/۰۹/۳۰ (2026-12-21) — **وضعیت:** پیش‌نویس برای تأیید پیش از اجرا
**مرجع:** دو راهنمای ارسالی کاربر (`ai_shop_manager_project_guide_fa-2.md` و `agent_harness_architecture_guide_fa.md`) + بررسی مستقیم سورس پروژه‌های متن‌باز در تاریخ همین سند.

---

## ۱. تصمیم‌های تأییدشده کاربر

| موضوع | تصمیم |
|---|---|
| نقطه شروع | اپ Standalone اندروید (فاز ۱ راهنمای دوم)، با مرز ماژولی آماده برای Remote |
| UI | Kotlin + Jetpack Compose، فارسی و RTL، مینیمال/مدرن |
| پلتفرم | Android، `minSdk 26` (الزام Runtime) |
| محدوده نسخه اول | فقط فروشگاه WooCommerce؛ داشبورد، محصولات، استعلام موجودی، چت Agent |
| MCP | اپ Harness دارد و MCP Client است؛ به هر MCP Server سازگار وصل می‌شود (فعلاً سرور مشخصی در دست نیست) |
| وردپرس | فرم‌ها/دکمه‌ها با WooCommerce REST مستقیم؛ Agent هم REST و هم MCP |
| Provider اولیه | OpenAI-compatible؛ معماری Provider-agnostic |
| موجودی | WooCommerce منبع حقیقت؛ Ledger محلی برای تاریخچه، Audit و مغایرت‌یابی |
| پول/تقویم | قابل تنظیم؛ پیش‌فرض تومان + تقویم شمسی |
| تست | گوشی اندروید واقعی کاربر |
| Secret | هیچ کلید ثابتی در APK/Git نیست؛ ورود توسط کاربر و ذخیره در Android Keystore |

## ۲. محدوده MVP (نسخه ۰.۱)

**داخل محدوده:**
- پوسته اپ: تم روشن/تاریک، Navigation Drawer، RTL کامل، فونت فارسی bundling‌شده (Vazirmatn، OFL).
- تنظیمات: آدرس فروشگاه، Consumer Key/Secret ووکامرس، پروفایل Provider (Base URL، Model، API Key)، سرورهای MCP (URL، Header، فعال/غیرفعال).
- داشبورد (خواندنی، مستقیم REST): فروش امروز، تعداد سفارش‌های امروز، محصولات کم‌موجود، وضعیت اتصال‌ها.
- محصولات: فهرست، جستجو، جزئیات ساده، استعلام موجودی توسط SKU.
- چت Agent: Provider OpenAI-compatible، استریم پاسخ، Toolهای محلی، اتصال MCP، ذخیره/بازیابی Session، کارت تأیید برای ابزارهای حساس.
- Audit Log محلی برای تغییرات و اجرای ابزارها.

**خارج از محدوده MVP (فازهای بعد):**
- ویرایش محصول/سفارش از UI (بعد از MVP، با تأیید)، فاکتور، پیام‌رسان‌ها (تلگرام/روبیکا/بله)، Remote Server، Developer Agent، Browser Automation، WireGuard/Relay.
- هیچ LLM محلی اجرا نمی‌شود؛ فقط API Provider.

## ۳. معماری کلان (Standalone)

```text
app (Compose UI + ViewModel)
  └─ core (مدل‌ها، قراردادها، Result/Error، IdempotencyKey)
       ├─ data/woo      → WooCommerce REST (Retrofit/OkHttp + Kotlinx Serialization)
       ├─ data/local    → Room (Cache، Ledger، Audit، Config) + Keystore
       ├─ agent-runtime → cc.noharry KMP Agent Runtime (includeBuild پین‌شده)
       │                    ├─ Provider Adapter (OpenAI-compatible)
       │                    ├─ Tool Registry اختصاصی (Shop Tools + MCP Tools)
       │                    ├─ Approval / Permission
       │                    └─ FlogSessionStore (ذخیره Session؛ بدون SQLite)
       └─ mcp           → MCP Client از agent-kit (Streamable HTTP / legacy)
```

- **UI هرگز مستقیم به Runtime یا HTTP وصل نمی‌شود**؛ از ViewModel/USecase و قرارداد `core` استفاده می‌کند.
- **AI-optional:** داشبورد و محصولات و استعلام موجودی بدون Provider کار می‌کنند؛ خطای AI فقط صفحه چت را تحت تأثیر قرار می‌دهد.
- **Invisible AI:** دکمه‌ها و فرم‌ها Usecase قطعی صدا می‌زنند؛ Agent فقط از طریق Tool Registry به همان Usecaseها دسترسی دارد.

### ساختار کد در MVP (اصلاح‌شده)
یک ماژول Gradle `:app` با مرزهای پکیجی:
`core/common`، `core/model`، `data/woo`، `data/local`، `data/secure`، `agent`، `feature/*`، `ui`، `nav`.
مرزها با Interface و قرارداد نگه داشته می‌شوند، نه با ۱۵ فایل build.gradle. جداکردن ماژول فقط وقتی که کامپایل/چرخهٔ تست واقعاً کند شود.

## ۴. هستهٔ Runtime (واقعیت‌های بررسی‌شده)

- مخزن `NoHarry/android-agent-runtime` اکنون با نام **KMP Agent Runtime** شناخته می‌شود؛ مجوز **MIT**.
- قابلیت‌ها طبق README و سورس: حلقه Agent مبتنی بر Coroutine، Session پایدار `.flog` (بدون SQLite)، Workspace مجازی sandbox، Toolهای داخلی و **MCP ریموت** (Streamable HTTP، سازگاری Legacy)، Skills، Subagent، **Approval Policy**، فشرده‌سازی Context، Adapterهای چند Provider (از جمله **OpenAI Chat/Responses**)، App Server.
- نسخه منتشرشده در Maven Central: **0.6.1 (API قدیمی 0.x)**؛ معماری جدید **1.0.0-SNAPSHOT** روی `main` است و هنوز منتشر نشده. Commit بررسی‌شده: `273c816` (2026-12-20).
- پلاگین‌ها/وابستگی‌ها در مخزن: **AGP 9.4.1، Kotlin 2.4.21، JDK 17، minSdk 26**.
- **تصمیم:** برای MVP نسخه `main` را با commit پین‌شده و از طریق `includeBuild` مصرف می‌کنیم (یا `publishToMavenLocal`)، نه `0.6.1`؛ چون MCP و Approval موردنیاز در معماری جدید است. این ریسک Snapshot با تست روی دستگاه واقعی و ثبت commit مدیریت می‌شود و در صورت بروز مشکل، سورس را Fork/پچ می‌کنیم.

## ۵. مدل داده محلی (Room) — پیش‌نویس

- `StoreProfile`: id، baseUrl، label، وضعیت اتصال (کلیدها جدا و در Keystore).
- `ProviderProfile`: id، name، baseUrl، model، enabled (API Key در Keystore).
- `McpServerConfig`: id، name، url، headerNames (مقادیر در Keystore)، enabled، آخرین وضعیت اتصال.
- `ProductCache` / `ProductVariationCache`: id، sku، name، price، regularPrice، stockStatus، stockQuantity، manageStock، parentId، updatedAt.
- `OrderCache` + `OrderLineCache`: سفارش‌های اخیر برای داشبورد/آفلاین.
- `InventoryLedgerEntry`: id، productId، variationId، sku، delta، type (SALE/RETURN/ADJUSTMENT/…)، source (WOO/SYNC/MANUAL/AGENT)، refOrderId، actor، reason، createdAt، idempotencyKey (یکتا).
- `AuditLog`: id، actor، action، toolName، riskLevel، approvalDecision، argsSummary (بدون Secret)، resultStatus، timestamp.
- `PendingApproval`: برای دیالوگ تأیید و بازیابی پس از قطع Program.
- Sessionهای چت در `.flog` نگه داشته می‌شوند (قرارداد Runtime)؛ فهرست و عنوان جلسات در Room آینه می‌شود.

**سیاست موجودی MVP (اصلاح‌شده):** WooCommerce مرجع است. در MVP به‌جای «Ledger» یک **Audit Trail** داریم (جدول `audit_log` در Room): تاریخچهٔ عملیات اپ/Agent + Snapshot موجودی هنگام خواندن. Ledger واقعی، رزرو و مغایرت‌یابی مال فاز بعد و نیازمند Backend پایدار است. هیچ کسر موجودی جدا از Woo انجام نمی‌شود؛ تغییر موجودی (فاز بعد) باید `manage_stock` را بررسی و با کنترل خوش‌بینانه (مقدار مطلق + مقدار قبلی) اجرا شود، چون WooCommerce هدر استاندارد `Idempotency-Key` ندارد.

## ۶. یکپارچه‌سازی‌ها

### WooCommerce REST
- پایه: `{storeUrl}/wp-json/wc/v3/` با **HTTPS اجباری**؛ کلیدها Basic Auth روی TLS.
- Endpointهای MVP: `system_status`/`settings` (تست اتصال)، `reports/sales`، `orders`، `products`، `products/{id}/variations`، `products?sku=`.
- خطاها: 401/403 (کلید/مجوز)، 404 (REST غیرفعال/URL غلط)، 429 (Rate limit) با پیام فارسی روشن.
- Timeout، Retry محدود و Backoff برای GET؛ عملیات نوشتن (فاز بعد) بدون Retry کورکورانه.

### MCP
- MCP Client از `agent-kit` (کلاس‌های `McpClient`/`StreamableMcpClient`)؛ پشتیبانی از MCP نسخه جدید و Legacy.
- افزودن سرور با URL و Header (مثلاً Authorization)؛ کشف خودکار Toolها؛ هر Tool خارجی به‌صورت پیش‌فرض **ASK/ریسک متوسط** و قابل Allowlist در تنظیمات.
- اولویت MVP: اتصال و فراخوانی امن یک سرور دلخواه + تست با یک سرور نمونه؛ الزام به MCP خاص وردپرس در MVP نیست.

### Provider (OpenAI-compatible)
- `OpenAiModelClient`Runtime با Base URL/Model/API Key قابل تنظیم؛ جریان Streaming؛ لغو درخواست.
- **Probe سازگاری**: تست سادهٔ Tool Call هنگام ذخیرهٔ Provider؛ در صورت عدم پشتیبانی، پیام روشن + حالت «چت بدون ابزار».
- تست‌ها با **Fake Model Client** اسکریپت‌شده انجام شوند تا رفتار Approval/RTL/خطا بدون هزینهٔ API تکرارپذیر باشد.

## ۷. ابزارها و سطوح ریسک (MVP)

| Tool | نوع | سطح | تأیید |
|---|---|---|---|
| `dashboard.summary` | محلی (REST) | Low | خیر |
| `products.search` | محلی (REST/کش) | Low | خیر |
| `inventory.get_by_sku` | محلی (REST) | Low | خیر |
| `orders.recent` | محلی (REST) | Low | خیر |
| `ledger.recent` | محلی (Room) | Low | خیر |
| `products.update_price` | محلی (REST) | High | صریح (فاز بعد) |
| `inventory.adjust` | محلی (REST+Ledger) | High | صریح (فاز بعد) |
| MCP خارجی | ریموت | پیش‌فرض Medium/ASK | قابل Allowlist |

هر Tool: Schema ورودی/خروجی مشخص، اعتبارسنجی، پیام خطای قابل فهم، ثبت در Audit. Human approval برای هر تغییر مالی/مخرب.

## ۸. امنیت و حریم خصوصی

- **هیچ ابزار HTTP خام یا Shell به مدل داده نمی‌شود**؛ فقط ابزارهای دامنه‌ای منتخب.
- **تأیید به هش آرگومان‌های همان فراخوانی گره می‌خورد** و بعد از تأیید دوباره اعتبارسنجی می‌شود.
- **خروجی Tool و MCP دادهٔ نامعتبر است، نه دستور**؛ سیاست روی «فراخوانی ابزار» اعمال می‌شود نه روی متن مدل.
- **MCP**: هر سرور با رضایت صریح کاربر، Namespace ابزار، محدودیت حجم/زمان‌پاسخ، ابزار نوشتنی پیش‌فرض ASK.
- **بودجه**: سقف گام، سقف توکن، Timeout، Cancel و تشخیص حلقه.
- API Keyها/Secretها در **Android Keystore** (با `EncryptedSharedPreferences` یا معادل امن)؛ هرگز در Room، Log، Crash report یا APK.
- `usesCleartextTraffic=false`؛ درخواست‌های HTTP رد می‌شوند (به‌جز شاید localhost برای تست که در Release خاموش است).
- **PII به Provider نرود**: خروجی ابزارهای Agent به‌صورت پیش‌فرض ماسک‌شده (نام/تلفن/ایمیل/آدرس مشتری)؛ Session در `.flog` رمزنگاری‌شده نیست، پس دادهٔ حساس وارد Context نشود.
- Backup خودکار اپ خاموش می‌شود تا Secret/Database خارج نشود؛ Screenshot در صفحه تنظیمات اختیاری/مسدود.
- Audit بدون داده حساس؛ ورودی‌های کاربر در Prompt به‌عنوان داده (نه دستور) در نظر گرفته می‌شوند؛ Tool Result نامعتبر/مخرب باید با تأیید اجرا شود.
- MCP Server ناشناس = کد/داده نامعتبر؛ نتایج آن به‌عنوان دستور اجرا نمی‌شود مگر Policy اجازه دهد.
- آفلاین: داده کش‌شده با برچسب «آخرین به‌روزرسانی» نمایش داده می‌شود؛ عملیات نوشتن آفلاین در MVP پشتیبانی نمی‌شود.

## ۹. صفحات UI (فارسی، RTL)

1. **داشبورد:** کارت‌های فروش امروز/سفارش‌ها/کم‌موجودها + وضعیت اتصال + Pull-to-refresh.
2. **محصولات:** جستجو، فیلتر موجودی، لیست با تصویر/قیمت/موجودی، جزئیات.
3. **موجودی (SKU):** ورودی SKU + نتیجه فوری؛ نمایش منبع داده و زمان آخرین همگام‌سازی.
4. **چت Agent:** جلسات، استریم پاسخ، نمایش Tool Call/نتیجه، کارت تأیید، خطای Provider.
5. **تنظیمات:** فروشگاه، Providerها، MCP Serverها، پول/تقویم، درباره/مجوزها، Audit Log.

## ۱۰. فازبندی اجرا

| فاز | خروجی | معیار پذیرش |
|---|---|---|
| ۰ (Spike زمان‌دار) | بیلد روی GitHub Actions؛ اجرای Runtime نمونه: استریم + Tool + Approval؛ اتصال MCP به یک سرور نمونه | APK روی دستگاه نصب می‌شود؛ اگر Runtime سبز نشد، Fork/پچ محدود یا حلقهٔ Agent سبک داخلی تصمیم‌گیری می‌شود |
| ۱ | اسکلت اپ + تنظیمات + اتصال Woo + داشبورد/محصولات/استعلام SKU (بدون AI) | با قطع Provider، همه این صفحات کار می‌کنند؛ کلید در Keystore است |
| ۲ | چت Agent + Runtime Adapter + Toolهای محلی + Approval + MCP Client + Session | Agent به فروشگاه با Tool محلی وصل می‌شود؛ Tool حساس بدون تأیید اجرا نمی‌شود؛ اتصال به یک MCP Server نمونه |
| ۳ (بعد MVP) | ویرایش محصول/موجودی/سفارش با تأیید، Ledger کامل، مغایرت‌یابی | تست‌های Idempotency و Audit |
| بعد | فاکتور، مشتریان، پیام‌رسان‌ها، Remote Server، Developer Agent، Browser/Relay | طبق راهنماهای ارسالی |

## ۱۱. تصمیم‌های باز (قبل از کد نهایی/فاز مربوطه)

- نام نمایشی اپ، نام پکیج (`ir.xxx.shopmanager`؟)، امضای APK (Keystore خود کاربر)، انتشار Play یا فقط APK.
- نسخه Android گوشی کاربر (بررسی `minSdk 26` کافی باشد).
- آدرس فروشگاه برای تست (در اپ وارد می‌شود؛ در چت/Git نوشته نشود) و اینکه REST API ووکامرس فعال است یا نه.
- مدل پیش‌فرض Provider (مثلاً یک مدل OpenAI-compatible).
- MCP Server نمونه برای تست.
- سبک بصری: رنگ برند/آیکون (پیش‌فرض: مینیمال با رنگ سبز تیره و سطح‌های روشن، Dark Mode هم پشتیبانی شود).

## ۱۲. ریسک‌ها و راهکار

- **Runtime هنوز Snapshot است:** پین commit + تست واقعی؛ در صورت نیاز پچ محدود در Fork.
- **Runtime Snapshot و ابزارهای SDK در این محیط ARM64:** بیلد روی GitHub Actions (x86-64) با commit پین‌شده؛ پورت `AgentRuntimePort` جلوی نوسان API را می‌گیرد.
- **نبود Android SDK محلی:** Java 21 و Node هست ولی SDK/Gradle/ADB نیست؛ فاز ۰ شامل دانلود Command-line Tools، Platform/Build-tools و نصب Gradle Wrapper است (نیاز به اینترنت پایدار و فضای دیسک؛ ~۲۶۷GB آزاد موجود است).
- **ناسازگاری Providerهای OpenAI-compatible در Tool Calling:** تست با یک مدل واقعی؛ Adapter اختصاصی در صورت نیاز.
- **تنوع MCP Serverها:** اتصال عمومی + تست نمونه؛ ابزار وردپرس خاص MVP نیست.
- **License:** جزئیات در بخش ۱۳؛ هیچ کد GPL/AGPL وارد اپ نمی‌شود مگر با تصمیم آگاهانه کاربر.

## ۱۳. بررسی مجوز پروژه‌های مرجع (بررسی مستقیم مخزن‌ها)

| پروژه | مجوز | نحوه استفاده |
|---|---|---|
| android-agent-runtime | MIT | Dependency مستقیم (`includeBuild` پین‌شده) |
| Xal | MIT | فقط الگوگیری معماری؛ در صورت نیاز کتابخانه با حفظ Notice |
| DSHBox | GPL-3.0 | مرجع/پیاده‌سازی جایگزین، بدون ورود کد به اپ |
| PalmClaw | AGPL-3.0 (دوگانه تجاری) | فقط مطالعه معماری/UX، بدون کد |
| Tarkh | AGPL-3.0 | فقط مطالعه ایده‌ها، بدون کد |
| Rakh | فایل LICENSE ندارد (در بررسی یافت نشد) | فقط الگوگیری مفهومی؛ هیچ کدی کپی نمی‌شود |

> نکته: نبود LICENSE به معنی «همه حقوق محفوظ» است، نه آزاد.

## ۱۴. معیار پذیرش MVP

- بدون AI: اتصال به Woo، داشبورد، جستجوی محصول، استعلام SKU با SKU واقعی کار کند و کلیدها در APK/Log نباشند.
- با AI: چت فارسی/انگلیسی با Provider OpenAI-compatible، اجرای `products.search` و `inventory.get_by_sku` از طریق Tool، نمایش نتیجه ساختاریافته.
- تأیید انسانی: یک Tool با ریسک High بدون تأیید صریح اجرا نشود؛ رد کردن = عدم اجرا.
- MCP: افزودن، تست اتصال، لیست Toolها و فراخوانی یک Tool از سرور نمونه با Policy ASK.
- پایداری: چرخش صفحه، قطع/وصل شبکه، بستن و باز کردن اپ → Session و داده‌ها حفظ شوند.
- **مسیر تأیید با ابزار آزمایشی dummy High-risk** تست می‌شود (بدون اثر روی فروشگاه) و در MVP هیچ نوشتن واقعی روی فروشگاه نیست.
- خروجی: APK قابل نصب + گزارش تست + فایل‌های تغییرکرده.
