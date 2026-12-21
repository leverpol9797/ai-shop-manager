# راهنمای انتخاب بیس و ترکیب پروژه‌ها برای ساخت Harness اندروید و سرور

**وضعیت سند:** پیشنهاد معماری و نقشه پیاده‌سازی\
**هدف:** ساخت یک اپ اندرویدی مدیریت فروشگاه و توسعه نرم‌افزار با دو حالت
اجرای مستقل و راه‌دور\
**تصمیم کلیدی:** در نسخه فعلی هیچ مدل زبانی محلی اجرا نمی‌شود؛ مدل‌ها از
طریق API/Provider استفاده می‌شوند.

------------------------------------------------------------------------

## 1. خلاصه تصمیم‌ها

### بیس اصلی

پروژه
**[NoHarry/android-agent-runtime](https://github.com/NoHarry/android-agent-runtime)**
به‌عنوان هسته اجرای Agent انتخاب شود.

این پروژه قرار نیست بیس کل اپلیکیشن یا رابط کاربری باشد. فقط Runtime و
قراردادهای مرتبط با اجرای Agent از آن استفاده می‌شود. اپلیکیشن، معماری
ماژول‌ها، رابط کاربری، مدیریت فروشگاه، Provider Manager، Tool Registry
اختصاصی و حالت Remote را خودمان توسعه می‌دهیم.

### پروژه‌های مکمل

  ---------------------------------------------------------------------------------------------------------------------------
  پروژه                                                                       نقش در محصول ما         نوع استفاده پیشنهادی
  --------------------------------------------------------------------------- ----------------------- -----------------------
  [android-agent-runtime](https://github.com/NoHarry/android-agent-runtime)   هسته اجرای Agent روی    استفاده مستقیم به‌عنوان
                                                                              Android و JVM           dependency یا ماژول جدا

  [DSHBox](https://github.com/WSK-build/DSHBox)                               مرورگر داخلی و ابزارهای بررسی و اقتباس ماژول‌های
                                                                              Browser Automation      مرورگر؛ انتقال کد فقط
                                                                                                      پس از بررسی مجوز و
                                                                                                      وابستگی

  [Rakh](https://github.com/amir-s/rakh)                                      قابلیت‌های Developer     الگوگیری معماری و
                                                                              Agent مانند فایل، Git،  انتخاب ابزارهای
                                                                              Diff و تأیید تغییرات    قابل‌انتقال

  [Xal](https://github.com/xal-sh/xal)                                        Plugin/Tool Registry،   الگوگیری معماری؛ بررسی
                                                                              Hooks، Skills و         امکان استفاده از
                                                                              توسعه‌پذیری              کتابخانه‌ها

  [PalmClaw](https://github.com/ModalityDance/PalmClaw)                       الگوی طراحی Agent       مرجع معماری و UX؛ نه
                                                                              موبایل، حافظه و         بیس اصلی
                                                                              ابزارهای Android        

  [Tarkh](https://github.com/RubenTorney/tarkh)                               ایده‌های Browser Agent،  مرجع قابلیت‌ها؛ فعلاً
                                                                              تحقیق و تعامل Agent با  بدون واردکردن موتور
                                                                              مرورگر                  Local Inference
  ---------------------------------------------------------------------------------------------------------------------------

**اصل مهم:** هیچ‌کدام از پروژه‌های مکمل را کامل و کورکورانه وارد محصول
نکنید. ابتدا ماژول، API، وابستگی‌ها، مجوز، امنیت و سازگاری آن با معماری
هدف بررسی شود.

------------------------------------------------------------------------

## 2. هدف محصول و محدوده نسخه اول

محصول یک اپ اندرویدی واحد با دو حالت اجرا خواهد بود:

### حالت A: Standalone / Local

اپ بدون نیاز به سرور اختصاصی کار کند.

-   رابط کاربری و Agent Runtime در خود اپ اندروید اجرا می‌شوند.
-   مدل از طریق اینترنت و API یک Provider فراخوانی می‌شود.
-   Toolهای مجاز Android در فرایند اپ اجرا می‌شوند.
-   Session و داده‌های محلی در SQLite ذخیره می‌شوند.
-   مرورگر داخلی از Android WebView استفاده می‌کند.
-   اتصال به MCP Serverهای راه‌دور امکان‌پذیر است.
-   برای کارهای سبک، اپ نباید به daemon یا سرویس خارجی اجباری وابسته
    باشد.

### حالت B: Remote / Server

اپ اندروید در این حالت GUI Client و کنترل‌پنل Runtime سرور است.

-   Runtime و Agentها روی Ubuntu Server اجرا می‌شوند.
-   ابزارهای سروری، MCP Serverها، Browser Automation و Workspace روی
    سرور اجرا می‌شوند.
-   کارهای طولانی و پس‌زمینه روی سرور ادامه پیدا می‌کنند.
-   ارتباط اپ و سرور با HTTPS و REST به‌همراه SSE یا WebSocket انجام
    می‌شود.
-   اجرای Shell و عملیات توسعه در Sandbox ایزوله انجام می‌شود.
-   اپ همان UI را حفظ می‌کند و فقط Runtime Adapter تغییر می‌کند.

### نکته درباره مدل هوش مصنوعی

در نسخه فعلی Local به معنی «اجرای Agent روی گوشی» است، نه اجرای مدل روی
گوشی. مدل از Providerهای API استفاده می‌کند. ماژول‌های Local LLM،
inference engine، quantization، GPU acceleration و مدیریت مدل محلی از
محدوده نسخه اول خارج‌اند؛ ولی Provider Interface طوری طراحی شود که افزودن
آن‌ها در آینده نیازمند بازنویسی Agent Runtime نباشد.

------------------------------------------------------------------------

## 3. معماری کلان

``` text
                         ANDROID APPLICATION
                     Kotlin + Jetpack Compose
                                  |
                         Application / UI Core
                                  |
                         Runtime Selector
                         /               \
                        /                 \
               Local Runtime          Remote Runtime
                    |                       |
          Android Agent Runtime       Linux JVM Runtime
                    |                       |
              Agent Manager            Agent Manager
                    |                       |
          +---------+---------+     +-------+----------+
          |                   |     |                  |
       Shop Agent       Developer Agent             Agents
          |                   |     |
          +---------+---------+     +-------+----------+
                    |                       |
               Shared Contracts: Agent API / Tool API / Events
                    |                       |
       +------------+-----------+-----------+----------------+
       |            |           |           |                |
    Providers    Tool       MCP Manager  Skills/Plugins   Permissions
                 Registry
       |            |           |           |                |
    Remote APIs  Android      Remote MCP  Plugin Modules  Approval
                 Tools        Servers
       |
  OpenAI-compatible / Anthropic-compatible / Custom APIs

Local-only implementations:
- SQLite / Room
- Android WebView
- Android Storage Access Framework
- Android-safe tools

Server-only implementations:
- PostgreSQL
- Filesystem workspace
- Playwright browser
- Docker sandbox
- Server-side MCP lifecycle manager
```

### اصل جداسازی

Agentها نباید مستقیماً به WebView، Playwright، SQLite، PostgreSQL یا
Shell وابسته شوند. آن‌ها باید از قراردادهای انتزاعی استفاده کنند. Runtime
Adapter و Tool Implementation مشخص می‌کنند عملیات در Android یا Ubuntu
چگونه اجرا شود.

------------------------------------------------------------------------

## 4. دقیقاً از هر پروژه چه برداریم؟

## 4.1. NoHarry/android-agent-runtime --- هسته اصلی

**آدرس:** https://github.com/NoHarry/android-agent-runtime

### استفاده شود

-   Agent Loop و چرخه تصمیم‌گیری/اجرای ابزار
-   Thread، Turn، Item و قراردادهای مکالمه
-   اجرای Streamed Response
-   اتصال به مدل‌های سازگار با OpenAI و Anthropic
-   Function Tools و فراخوانی ابزارها
-   MCP Client
-   Session و Conversation History
-   Skills و Subagents در حدی که API پایدار و موردنیاز باشد
-   Hooks و Policy/Approval در حدی که با Permission Manager محصول سازگار
    باشد
-   Virtual Filesystem و Workspace abstraction، پس از ارزیابی امنیت و
    محدودیت‌ها
-   لایه Android و ذخیره‌سازی محلی ارائه‌شده توسط پروژه، پس از تست

### استفاده نشود یا فعلاً غیرفعال بماند

-   ماژول‌های Experimental App Server به‌عنوان پایه معماری Remote
-   ماژول‌های JavaScript/QuickJS، مگر اینکه یک نیاز واقعی و آزموده‌شده
    ایجاد شود
-   کنترل Accessibility و Screen Automation، مگر با مجوز روشن کاربر و
    بررسی سیاست‌های Android
-   هر قابلیت Local Inference که خارج از محدوده نسخه فعلی است

### روش ادغام

1.  نسخه و API واقعی آخرین Release را در زمان شروع بررسی کنید.
2.  ابتدا پروژه را بدون تغییر در یک نمونه Android مستقل Build کنید.
3.  یک Provider آزمایشی وصل کنید.
4.  یک Tool ساده مانند `get_app_info` ثبت کنید.
5.  Session را ذخیره و پس از بستن و بازکردن اپ بازیابی کنید.
6.  یک MCP Server آزمایشی وصل کنید.
7.  عملکرد Approval و Interrupt را تست کنید.
8.  پس از موفقیت، Runtime را به‌عنوان dependency یا Git
    submodule/Composite Build نگه دارید؛ سورس آن را بی‌دلیل با کد محصول
    ادغام نکنید.

**هشدار سازگاری:** مستندات پروژه، نسخه Kotlin/JDK/minSdk و روش ذخیره‌سازی
را در همان commit یا release انتخابی کنترل کنید. نسخه‌ها و مختصات Maven
را از README قدیمی حدس نزنید. تست واقعی Gradle و دستگاه مرجع ملاک است.

------------------------------------------------------------------------

## 4.2. DSHBox --- مرورگر داخلی و Browser Tools

**آدرس:** https://github.com/WSK-build/DSHBox

### بخش‌هایی که بررسی شوند

-   `browser-api`
-   `browser-runtime`
-   `browser-bridge`
-   `browser-devtools`
-   مدیریت Tabها
-   Navigation و History
-   مدیریت Download و Bookmark در صورت نیاز
-   کلیک، تایپ و اسکرول
-   استخراج متن و ساختار صفحه
-   Screenshot
-   انتخاب بخشی از صفحه و ارسال Context به Agent
-   قرارداد ابزارهای Browser Use

### معماری موردنظر ما

مرورگر به‌صورت یک ماژول مستقل با قرارداد مشخص پیاده‌سازی شود:

``` text
BrowserPort
  - open(url)
  - navigate(url)
  - back()
  - forward()
  - reload()
  - getTabs()
  - selectTab(tabId)
  - getPageText()
  - getPageMetadata()
  - click(selectorOrTarget)
  - type(target, text)
  - scroll(direction, amount)
  - screenshot()
  - closeTab(tabId)
```

در Android، پیاده‌سازی این قرارداد با WebView و قابلیت‌های امن Android
انجام شود. در سرور، پیاده‌سازی متناظر با Playwright باشد. قرارداد مشترک
است، ولی همه قابلیت‌ها الزاماً در هر دو محیط قابل ارائه نیستند؛ برای همین
Browser Capabilities باید قابل پرس‌وجو باشد.

### نکات امنیتی

-   دسترسی Browser به فایل‌های محلی به‌صورت پیش‌فرض ممنوع باشد.
-   کوکی‌ها و نشست‌های سایت‌ها بین Agentها یا کاربران مشترک نشوند.
-   عملیات حساس مانند ارسال فرم، خرید، پرداخت، حذف و انتشار محتوا
    نیازمند Approval باشند.
-   صفحه وب غیرقابل‌اعتماد تلقی شود؛ محتوای آن نباید بتواند دستورهای
    سیستمی یا Policy را بازنویسی کند.
-   DevTools/CDP فقط در محیط توسعه یا با کنترل دسترسی فعال شود.

### مجوز

پروژه با GPL-3.0 معرفی شده است. پیش از کپی یا اقتباس کد، اثر الزامات GPL
بر توزیع اپ و کل محصول بررسی حقوقی شود. اگر سازگاری مجوزی تأیید نشد، از
API/ایده‌ها الگو بگیرید و پیاده‌سازی مستقل انجام دهید.

------------------------------------------------------------------------

## 4.3. Rakh --- ابزارهای Developer Agent

**آدرس:** https://github.com/amir-s/rakh

### قابلیت‌هایی که بررسی شوند

-   File Read / Write / Search
-   نمایش Diff قبل از اعمال تغییر
-   تأیید تغییرات فایل
-   Git Status / Diff / Commit
-   Git Worktree و جداسازی کارها
-   Shell Command با Approval
-   مدیریت Workspace
-   MCP Registry
-   نمایش خروجی و خطاهای ابزار

### آنچه باید خودمان پیاده کنیم

ابزارهای Developer Agent باید از یک قرارداد مستقل استفاده کنند:

``` text
DeveloperWorkspace
  - listFiles(path)
  - readFile(path)
  - writeFile(path, content)
  - searchFiles(query, path)
  - createPatch(diff)
  - applyPatch(patchId)
  - gitStatus()
  - gitDiff()
  - gitCommit(message)
  - runCommand(command, args, workingDirectory)
```

این قرارداد نباید به اجرای آزاد Shell منجر شود.

**Android:** فقط دسترسی به پوشه‌های انتخاب‌شده توسط کاربر از طریق Storage
Access Framework و عملیات محدود. اجرای Shell آزاد و دسترسی به کل
فایل‌سیستم ممنوع.

**Ubuntu:** Workspace اختصاصی، کاربر غیر root، Sandbox، محدودیت
CPU/RAM/زمان، کنترل شبکه خروجی، Mountهای محدود و ثبت Audit Log. عملیات
`delete`، `git push`، `deploy`، تغییر تنظیمات سرور و دسترسی به Secretها
نیازمند تأیید صریح باشند.

### مجوز

مجوز و وابستگی‌های هر ماژول Rakh قبل از کپی کد بررسی شود. تا زمان تأیید،
آن را مرجع طراحی بدانید، نه منبع کپی مستقیم.

------------------------------------------------------------------------

## 4.4. Xal --- Plugin، Tool Registry و Hooks

**آدرس:** https://github.com/xal-sh/xal

### از آن الگو بگیریم

-   Plugin-first architecture
-   ثبت Provider و Tool
-   Hooks قبل و بعد از اجرای Tool
-   Skills
-   Background Jobs
-   Subagents
-   Session و Workflow
-   سازوکار توسعه قابلیت‌ها بدون تغییر هسته

### طراحی پیشنهادی Tool Manifest

هر Tool باید یک تعریف قابل‌اعتبارسنجی داشته باشد:

``` json
{
  "id": "shop.get_product",
  "name": "Get Product",
  "version": "1.0.0",
  "description": "Retrieve a WooCommerce product",
  "inputSchema": {},
  "outputSchema": {},
  "permissions": ["woocommerce.products.read"],
  "riskLevel": "low",
  "requiresApproval": false,
  "timeoutMs": 15000,
  "executionTargets": ["android", "server"],
  "capabilities": []
}
```

این فقط نمونه قرارداد است؛ Schema واقعی باید با JSON Schema استاندارد و
اعتبارسنجی سمت اجرا پیاده شود.

### چرخه اجرای Tool

1.  Agent ابزار را درخواست می‌کند.
2.  Tool Registry شناسه و Schema را بررسی می‌کند.
3.  Permission Manager مجوز کاربر و Agent را بررسی می‌کند.
4.  در صورت نیاز Approval گرفته می‌شود.
5.  Execution Adapter هدف اجرا را انتخاب می‌کند.
6.  Tool با Timeout و محدودیت منابع اجرا می‌شود.
7.  خروجی با Output Schema اعتبارسنجی می‌شود.
8.  نتیجه و رویداد Audit ثبت می‌شوند.
9.  نتیجه به Agent برمی‌گردد.

### اصل مهم

مدل زبانی مرجع مجوز نیست. حتی اگر مدل درخواست اجرای یک ابزار را بدهد،
Permission Manager باید مستقل از مدل آن را مجاز یا رد کند.

------------------------------------------------------------------------

## 4.5. PalmClaw --- مرجع معماری Agent موبایل

**آدرس:** https://github.com/ModalityDance/PalmClaw

برای مطالعه این بخش‌ها:

-   سازمان‌دهی Agentها در اپ اندروید
-   مدیریت Session و Memory
-   اتصال ابزارها به قابلیت‌های Android
-   مدیریت کارهای طولانی
-   ساختار Kotlin و Compose
-   جداسازی UI از Agent Runtime

در نسخه اول کد آن را وارد نکنید، مگر اینکه یک ماژول مشخص با نیاز روشن
پیدا شود و مجوز و وابستگی آن بررسی شده باشد.

**مجوز اعلام‌شده: AGPL-3.0.** این موضوع برای محصول تجاری و بسته اهمیت
دارد؛ استفاده به‌عنوان مرجع معماری از کپی مستقیم کد کم‌ریسک‌تر است.

------------------------------------------------------------------------

## 4.6. Tarkh --- مرجع قابلیت‌های Browser Agent و Research

**آدرس:** https://github.com/RubenTorney/tarkh

قابلیت‌های قابل بررسی:

-   Browser Use Agent
-   Research و جمع‌آوری اطلاعات
-   تعامل Agent با صفحات وب
-   اتصال Agentهای خارجی
-   طراحی جریان‌های چندمرحله‌ای

در نسخه فعلی، موتورهای Local Inference و قابلیت‌های وابسته به مدل محلی
وارد نشوند.

**مجوز اعلام‌شده: AGPL-3.0-or-later به‌همراه گزینه تجاری.** پیش از استفاده
از کد، شرایط دقیق مجوز نسخه موردنظر و اثر آن بر محصول بررسی شود.

------------------------------------------------------------------------

## 5. ماژول‌هایی که باید خودمان بسازیم

این بخش‌ها هویت اختصاصی محصول هستند و نباید به یک پروژه جانبی وابسته
شوند.

### 5.1. Application Core

-   Runtime Selector
-   Navigation و UI State
-   مدیریت کاربران و تنظیمات
-   مدیریت خطا و وضعیت Offline
-   Notification و Background Task
-   Import/Export و Backup

### 5.2. Provider Manager

امکانات:

-   افزودن و ویرایش Provider
-   Provider Type و Protocol
-   Base URL
-   API Key و Secretها
-   دریافت فهرست مدل‌ها در صورت پشتیبانی
-   انتخاب مدل برای هر Agent
-   تنظیم Headers، Timeout و پارامترهای درخواست
-   تست اتصال
-   Streaming
-   پشتیبانی از OpenAI-compatible و Anthropic-compatible
-   مدیریت خطا، Retry و Rate Limit
-   انتخاب Route برای هر Provider در حالت سرور

کلیدهای API نباید در APK، سورس، Log یا فایل پیکربندی عمومی قرار بگیرند.
در Android از ذخیره‌سازی امن مبتنی بر Android Keystore استفاده شود؛ در
سرور از Secret Store یا متغیرهای محیطی امن و دسترسی محدود استفاده شود.

### 5.3. Shop Agent و WooCommerce

اتصال فروشگاه باید از Backend/Connector اختصاصی انجام شود، نه اینکه مدل
مستقیماً به دیتابیس WordPress دسترسی داشته باشد.

ماژول‌ها:

-   WooCommerce Connector
-   Product Manager
-   Variation و SKU Manager
-   Order Manager
-   Customer Manager
-   Inventory Manager
-   Invoice Manager
-   Webhook Receiver
-   Messaging Adapters

### 5.4. انبارداری و تراکنش‌ها

-   ثبت Ledger برای همه تغییرات موجودی
-   پشتیبانی از خرید، فروش حضوری، سفارش سایت، مرجوعی و اصلاح موجودی
-   Reservation برای موجودی سفارش‌های باز
-   Idempotency برای جلوگیری از اجرای دوباره رویداد
-   Reconciliation با موجودی WooCommerce
-   ثبت منبع هر تغییر
-   تعیین Source of Truth و جلوگیری از دوبار کم‌شدن موجودی

قبل از پیاده‌سازی، باید مشخص شود موجودی مرجع WooCommerce است یا سرویس
انبارداری اختصاصی. این تصمیم روی Webhookها و تراکنش‌ها اثر مستقیم دارد.

### 5.5. Messaging Adapters

برای هر سرویس یک Adapter مستقل با قابلیت‌های واقعی همان سرویس:

``` text
MessagingAdapter
  - capabilities()
  - sendText()
  - sendImage()
  - sendDocument()
  - receiveUpdates()
  - verifyWebhook()
```

تلگرام، روبیکا و بله نباید با فرض یکسان‌بودن APIها پیاده‌سازی شوند. قابلیت
هر کدام باید با مستندات رسمی و محدودیت‌های واقعی آن سرویس تطبیق داده شود.

------------------------------------------------------------------------

## 6. قراردادهای مشترک Android و Linux

برای اینکه یک Agent در هر دو حالت کار کند، قراردادها مشترک باشند و
پیاده‌سازی‌ها جدا.

  قابلیت            Android Local            Ubuntu Remote
  ----------------- ------------------------ ------------------------------------
  Agent Runtime     Android/JVM Runtime      JVM Runtime
  Provider          API Client               API Client
  Session           SQLite                   PostgreSQL یا Storage Adapter سرور
  Browser           WebView                  Playwright
  File Access       SAF و پوشه مجاز          Workspace محدود
  Shell             غیرفعال یا بسیار محدود   Sandbox
  MCP               MCP Client               MCP Client و مدیریت Server
  Background Jobs   WorkManager در حد نیاز   Queue/Worker سرور
  Secrets           Android Keystore         Secret Store سرور
  Audit             Local Event Log          Audit Store سرور

### هشدار درباره اشتراک Runtime

وجود ماژول Android و JVM در یک پروژه به معنی یکسان‌بودن کامل محیط اجرا
نیست. پیش از انتخاب نهایی، یک نمونه JVM روی Ubuntu اجرا و این موارد
بررسی شود:

-   وابستگی به Android SDK یا Android Context
-   ذخیره‌سازی Session و امکان استفاده از PostgreSQL
-   اجرای Streaming
-   MCP Client
-   Cancellation و Interrupt
-   مدیریت Thread و Coroutine
-   سازگاری نسخه Kotlin/JDK
-   رفتار در اجرای هم‌زمان چند کاربر

اگر Runtime مستقیماً به SQLite وابسته باشد، باید Storage Interface مناسب
طراحی شود یا Adapter/پیاده‌سازی ذخیره‌سازی جداگانه اضافه شود. فرض نکنید
SQLite اندروید خودبه‌خود روی سرور به PostgreSQL تبدیل می‌شود.

------------------------------------------------------------------------

## 7. پروتکل ارتباط اپ با سرور

اپ در Remote Mode باید از API مشخص استفاده کند:

### REST

برای عملیات معمول:

-   ایجاد و فهرست Session
-   دریافت Agentها
-   تنظیم Provider
-   ثبت Task
-   مدیریت Approval
-   خواندن تاریخچه
-   مدیریت Workspace

### SSE یا WebSocket

برای رویدادهای زنده:

-   Token Stream
-   Tool Started / Tool Completed
-   Approval Required
-   Task Progress
-   Agent Status
-   Error
-   Session Updated

### امنیت ارتباط

-   HTTPS اجباری
-   احراز هویت با Token قابل ابطال و چرخش
-   مجوزدهی در سطح کاربر، Agent، Workspace و Tool
-   Rate Limit
-   ثبت Audit
-   اعتبارسنجی ورودی
-   محافظت در برابر Replay و CSRF در نقاط لازم
-   عدم افشای Secret در پاسخ API
-   امکان قطع نشست و لغو Task

------------------------------------------------------------------------

## 8. امنیت و Permission Model

هر Tool باید سطح ریسک داشته باشد:

  -----------------------------------------------------------------------
  سطح                     نمونه                   سیاست
  ----------------------- ----------------------- -----------------------
  Low                     خواندن موجودی، خواندن   معمولاً بدون تأیید، با
                          فایل مجاز               مجوز قبلی

  Medium                  ویرایش توضیحات محصول،   نمایش Diff یا تأیید طبق
                          تغییر فایل Workspace    تنظیمات

  High                    حذف محصول، تغییر        تأیید صریح
                          موجودی، ارسال پیام      
                          انبوه                   

  Critical                پرداخت، انتشار، Deploy، تأیید قوی و ثبت Audit؛
                          حذف گسترده، دسترسی به   برخی عملیات ممکن است در
                          Secret                  Local ممنوع باشند
  -----------------------------------------------------------------------

قواعد:

1.  مجوزها در سمت اجرا بررسی شوند، نه فقط در UI.
2.  Agentها به‌صورت پیش‌فرض کمترین دسترسی را داشته باشند.
3.  ابزارهای حساس برای هر Agent جداگانه فعال شوند.
4.  عملیات حساس دارای Approval ID و نتیجه قابل پیگیری باشند.
5.  درخواست تأیید باید خلاصه دقیق اثر عملیات را نشان دهد.
6.  Tool Timeout و محدودیت حجم ورودی/خروجی اجباری باشد.
7.  متن صفحات وب، فایل‌ها و پیام‌های دریافتی داده غیرقابل‌اعتماد محسوب
    شوند.
8.  Prompt Injection نباید بتواند Policy یا Permission را تغییر دهد.

------------------------------------------------------------------------

## 9. مجوز نرم‌افزار و استفاده از کد دیگران

پیش از کپی هر فایل یا ماژول:

1.  فایل LICENSE همان Repository و همان نسخه بررسی شود.
2.  مجوز وابستگی‌های مستقیم و Native بررسی شود.
3.  فایل‌های دارای Header یا مجوز متفاوت شناسایی شوند.
4.  تغییرات و منشأ کدهای اقتباس‌شده ثبت شوند.
5.  الزامات انتشار سورس، Notice و Attribution رعایت شوند.
6.  در صورت ناسازگاری مجوز، فقط از ایده و قرارداد عمومی استفاده و
    پیاده‌سازی مستقل انجام شود.

مجوزهای شناخته‌شده در بررسی اولیه:

  -----------------------------------------------------------------------
  پروژه                   مجوز گزارش‌شده           اقدام
  ----------------------- ----------------------- -----------------------
  android-agent-runtime   MIT                     گزینه مناسب‌تر برای
                                                  استفاده مستقیم؛ بازبینی
                                                  مجوز Dependencies لازم
                                                  است

  DSHBox                  GPL-3.0                 بررسی حقوقی پیش از
                                                  اقتباس کد

  PalmClaw                AGPL-3.0                ترجیحاً مرجع معماری، مگر
                                                  پس از بررسی حقوقی

  Tarkh                   AGPL-3.0-or-later و     شرایط دقیق نسخه و مجوز
                          گزینه تجاری             تجاری بررسی شود

  Rakh                    نیازمند بازبینی LICENSE تا تأیید، الگوگیری
                          نسخه انتخابی            معماری

  Xal                     نیازمند بازبینی LICENSE تا تأیید، الگوگیری
                          نسخه انتخابی            معماری
  -----------------------------------------------------------------------

این جدول جایگزین بررسی حقوقی نیست. مجوز باید از خود Repository، فایل‌های
هر ماژول و وابستگی‌ها در زمان شروع پروژه تأیید شود.

------------------------------------------------------------------------

## 10. ساختار پیشنهادی Repository محصول

ساختار زیر هدف معماری است، نه الزام به ایجاد همه پوشه‌ها در روز اول:

``` text
shop-agent-platform/
├── android/
│   ├── app/
│   ├── core/
│   │   ├── ui/
│   │   ├── navigation/
│   │   ├── runtime-api/
│   │   ├── runtime-local/
│   │   ├── runtime-remote/
│   │   ├── provider/
│   │   ├── tool-api/
│   │   ├── tool-registry/
│   │   ├── permissions/
│   │   ├── session/
│   │   ├── memory/
│   │   ├── skills/
│   │   └── mcp/
│   ├── features/
│   │   ├── dashboard/
│   │   ├── products/
│   │   ├── inventory/
│   │   ├── orders/
│   │   ├── customers/
│   │   ├── invoices/
│   │   ├── browser/
│   │   ├── agents/
│   │   ├── developer-workspace/
│   │   └── settings/
│   └── platform/
│       ├── browser-webview/
│       ├── storage-android/
│       └── tools-android/
│
├── server/
│   ├── app/
│   ├── runtime-jvm/
│   ├── api/
│   ├── auth/
│   ├── provider/
│   ├── tool-execution/
│   ├── mcp-manager/
│   ├── browser-playwright/
│   ├── workspace/
│   ├── sandbox/
│   ├── jobs/
│   ├── persistence/
│   └── audit/
│
├── shared/
│   ├── agent-contracts/
│   ├── tool-contracts/
│   ├── event-contracts/
│   └── schemas/
│
├── integrations/
│   ├── woocommerce/
│   ├── telegram/
│   ├── bale/
│   └── rubika/
│
├── deployment/
│   ├── docker/
│   ├── compose/
│   └── scripts/
│
├── docs/
│   ├── architecture/
│   ├── security/
│   ├── api/
│   └── decisions/
│
└── LICENSES/
    ├── THIRD_PARTY_NOTICES.md
    └── THIRD_PARTY_LICENSES/
```

پیشنهاد می‌شود قراردادهای مشترک تا حد امکان مستقل از Android و Server
باشند. اگر اشتراک Kotlin Multiplatform در عمل پیچیدگی بیشتری ایجاد کرد،
قراردادها را با OpenAPI/JSON Schema تعریف کنید و مدل‌های هر پلتفرم را جدا
تولید یا پیاده‌سازی کنید.

------------------------------------------------------------------------

## 11. نقشه اجرای مرحله‌ای

### فاز صفر --- بررسی فنی و حقوقی

-   Clone کردن پروژه‌های منتخب
-   ثبت Commit/Release بررسی‌شده
-   بررسی LICENSE و Dependencies
-   ساخت جدول قابلیت‌ها و APIهای قابل استفاده
-   ثبت نتایج در `docs/third-party-evaluation.md`

**خروجی:** تصمیم مستند درباره هر پروژه؛ بدون شروع کپی کد.

### فاز یک --- PoC هسته Android

روی دستگاه Android واقعی:

-   Build نمونه Android Agent Runtime
-   اتصال به یک Provider API
-   اجرای یک Agent
-   ثبت Tool ساده
-   اجرای Tool Calling
-   Streaming پاسخ
-   ذخیره و بازیابی Session
-   تست Approval و Interrupt
-   تست یک MCP Server

**معیار پذیرش:** اپ بدون سرور اختصاصی اجرا شود و بتواند با مدل API
مکالمه کند، Tool محلی را اجرا کند و Session را بازیابی کند.

### فاز دو --- اسکلت اپ و Runtime Adapter

-   ساخت اپ Kotlin + Jetpack Compose
-   ساخت Local Runtime Adapter
-   تعریف Runtime Interface
-   تعریف Provider Interface
-   تعریف Tool API و Permission API
-   ساخت صفحه Agent و Settings

**معیار پذیرش:** UI به پیاده‌سازی خاص Runtime وابسته نباشد.

### فاز سه --- Browser و Tool Registry

-   بررسی کد DSHBox
-   پیاده‌سازی Browser WebView
-   تعریف BrowserPort و Capability Discovery
-   ساخت Tool Registry
-   تعریف Manifest و Schema Validation
-   Approval و Audit برای ابزارها

**معیار پذیرش:** Shop Agent و Developer Agent بتوانند از یک Browser
Module مشترک استفاده کنند.

### فاز چهار --- Shop Agent

-   اتصال امن WooCommerce
-   خواندن محصولات، SKU، سفارش و مشتری
-   عملیات تغییر محصول با Approval
-   طراحی Inventory Ledger و Idempotency
-   Webhook و Reconciliation
-   فاکتور و فروش دستی
-   Adapterهای پیام‌رسان بر اساس API رسمی

**معیار پذیرش:** عملیات فروشگاهی قابل پیگیری، تکرارناپذیر و قابل بازبینی
باشند.

### فاز پنج --- Developer Agent

-   Workspace
-   File Search/Read/Write
-   Diff و Patch
-   Git Status/Diff/Commit
-   MCP Tools
-   Shell محدود و Approval
-   ثبت Audit

در Android فقط ابزارهای مجاز و محدود ارائه شوند؛ ابزارهای توسعه کامل به
سرور منتقل شوند.

### فاز شش --- Linux Runtime و Remote Mode

-   اجرای نمونه JVM Runtime روی Ubuntu
-   طراحی Persistence Adapter سرور
-   API احراز هویت‌شده
-   REST و SSE/WebSocket
-   Playwright
-   Workspace و Docker Sandbox
-   Background Jobs
-   Audit و مدیریت Secretها
-   Remote Runtime Adapter در Android

**معیار پذیرش:** اپ بتواند بین Local و Remote جابه‌جا شود و در Remote
Mode اجرای Agent و Tool واقعاً روی سرور انجام شود.

### فاز هفت --- سخت‌سازی و انتشار

-   تست امنیتی
-   تست قطع و وصل شبکه
-   تست بازیابی Session
-   تست چند کاربر و چند Agent
-   تست محدودیت منابع
-   Backup و Restore
-   بررسی مجوزهای Third-party
-   تهیه راهنمای نصب سرور و راهنمای کاربر

------------------------------------------------------------------------

## 12. تست‌های الزامی روی گوشی مرجع

پیش از تعهد به Runtime، روی گوشی واقعی و نه فقط Emulator این موارد
اندازه‌گیری شوند:

-   زمان Cold Start اپ
-   زمان ساخت Runtime
-   RAM مصرفی در حالت idle
-   RAM هنگام Streaming و Tool Calling
-   اندازه APK/AAB با و بدون ماژول‌های اختیاری
-   مصرف باتری در اجرای طولانی
-   پایداری Coroutine و Cancellation
-   رفتار هنگام رفتن اپ به Background
-   بازیابی Session پس از Force Stop
-   عملکرد WebView در صفحات سنگین
-   عملکرد MCP در شبکه ناپایدار

برای هر اندازه‌گیری مقدار واقعی ثبت شود؛ از واژه‌هایی مثل «سبک»، «کم‌مصرف»
یا «سریع» بدون Benchmark استفاده نشود.

------------------------------------------------------------------------

## 13. دستورالعمل برای Agent توسعه‌دهنده

Agent توسعه‌دهنده باید این اصول را رعایت کند:

1.  قبل از تغییر کد، Repository و ساختار واقعی پروژه را بررسی کند.
2.  قابلیت‌های پروژه‌های مرجع را از روی سورس و تست‌ها تأیید کند؛ صرفاً به
    README اکتفا نکند.
3.  هیچ پروژه‌ای را کامل و بدون تحلیل وارد محصول نکند.
4.  ابتدا PoC کوچک بسازد و معیار پذیرش هر فاز را اجرا کند.
5.  وابستگی‌ها و مجوز هر کد اقتباس‌شده را ثبت کند.
6.  Runtime، UI، Provider، Tool Registry، Permission و Persistence را از
    هم جدا نگه دارد.
7.  Local Mode را به وجود سرور وابسته نکند.
8.  Remote Mode را صرفاً Proxy به گوشی نسازد؛ اجرای واقعی Agent و ابزارها
    باید روی سرور باشد.
9.  هیچ API Key یا Secret را در سورس، APK، Log یا Git Commit قرار ندهد.
10. هیچ Shell آزاد یا اجرای دستورات با دسترسی root در سرور ایجاد نکند.
11. عملیات حساس فروشگاه و Developer Workspace را بدون Permission و
    Approval اجرا نکند.
12. در هر فاز Build، تست و گزارش تغییرات ارائه کند.
13. اگر API یا قابلیت موردنیاز در پروژه مرجع وجود ندارد، آن را جعل یا
    فرض نکند؛ محدودیت را مستند و راه‌حل مستقل پیشنهاد کند.
14. از اضافه‌کردن Local LLM، موتور Inference، Quantization و GPU Runtime
    در نسخه فعلی خودداری کند.

------------------------------------------------------------------------

## 14. تصمیم نهایی

ترکیب پیشنهادی برای شروع:

-   **Base Runtime:** `NoHarry/android-agent-runtime`
-   **Android UI:** توسعه اختصاصی با Kotlin و Jetpack Compose
-   **Browser:** ماژول مستقل؛ بررسی و اقتباس مشروط از DSHBox
-   **Developer Agent:** پیاده‌سازی اختصاصی با الگوگیری از Rakh
-   **Plugin/Tool Architecture:** طراحی اختصاصی با الگوگیری از Xal
-   **Mobile Agent Architecture:** مطالعه PalmClaw
-   **Browser/Research Agent Ideas:** مطالعه Tarkh
-   **Shop Agent:** توسعه اختصاصی
-   **Linux Runtime:** ابتدا PoC با JVM Runtime؛ سپس API و Sandbox
    اختصاصی
-   **Model Execution:** فقط Provider API؛ بدون Local LLM در نسخه فعلی

**اصل راهبردی:** از پروژه‌ها قابلیت‌های مشخص و قابل‌آزمایش بگیریم، نه اینکه
محصول را به مجموعه‌ای از Forkهای به‌هم‌چسبیده تبدیل کنیم. قراردادهای مشترک،
مرز ماژول‌ها، امنیت، مجوزها و معیارهای پذیرش باید متعلق به خود محصول
باشند.
