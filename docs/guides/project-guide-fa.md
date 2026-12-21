# راهنمای طراحی و ساخت اپلیکیشن هوشمند مدیریت فروشگاه

**نام موقت پروژه:** AI Shop Manager\
**وضعیت سند:** پیش‌نویس معماری و محدوده محصول --- قابل بازبینی و تکمیل
پیش از شروع توسعه\
**زبان رابط کاربری:** فارسی و راست‌چین (RTL)\
**پلتفرم اصلی:** Android

------------------------------------------------------------------------

## 1. چشم‌انداز پروژه

هدف ساخت یک اپلیکیشن اندرویدی برای مدیریت فروشگاه وردپرسی مبتنی بر
WooCommerce است؛ اپلیکیشنی که علاوه بر مدیریت محصولات، سفارش‌ها، مشتریان،
انبار و فاکتور، به پیام‌رسان‌های تلگرام، روبیکا و بله متصل شود و یک
Harness/Agent Runtime قابل توسعه نیز داشته باشد.

این محصول صرفاً یک چت‌بات نیست. اصل طراحی آن **رابط عملیاتی با هوش مصنوعی
نامرئی (Invisible AI)** است:

-   کارهای روزمره از طریق فرم، فیلتر، جستجو و دکمه انجام شوند.
-   برای کارهای ساده و قطعی، مستقیماً API یا ابزار مربوطه اجرا شود و مدل
    زبانی فراخوانی نشود.
-   ایجنت در پس‌زمینه ابزارها را اجرا کند و نتیجه ساختاریافته را در رابط
    کاربری نمایش دهد.
-   چت با ایجنت نیز وجود داشته باشد؛ برای درخواست‌های پیچیده، تحلیل،
    تحقیق، برنامه‌ریزی و توسعه نرم‌افزار.
-   قطع بودن مدل هوش مصنوعی نباید عملیات پایه فروشگاه را مختل کند.

### اهداف اصلی

1.  مدیریت سریع فروشگاه WooCommerce از گوشی.
2.  یکپارچه‌سازی موجودی فروش سایت، حضوری و پیام‌رسان‌ها.
3.  ثبت فاکتور و سفارش دستی.
4.  اتصال به Telegram، Rubika و Bale از طریق API/Adapter.
5.  داشتن Harness مستقل از Provider و مدل هوش مصنوعی.
6.  پشتیبانی از ابزارهای داخلی، MCP، Shell و ابزارهای توسعه.
7.  امکان افزودن Provider سفارشی و انتخاب مسیر شبکه برای هر Provider.
8.  امکان استفاده از WireGuard و Relayهای HTTP برای دسترسی شبکه‌ای، با
    رعایت محدودیت‌های سرویس مقصد.
9.  قابلیت توسعه و نگهداری بلندمدت، بدون قفل‌شدن به یک فروشنده یا مدل.

------------------------------------------------------------------------

## 2. اصول غیرقابل مذاکره طراحی

-   **API-first:** منطق کسب‌وکار در Backend باشد، نه در صفحات Android.
-   **AI-optional:** عملیات عادی بدون AI کار کنند.
-   **Provider-agnostic:** ابزارها به مدل خاصی وابسته نباشند.
-   **Single source of truth:** منبع حقیقت موجودی و سفارش‌ها مشخص و واحد
    باشد.
-   **Idempotency:** اجرای دوباره یک درخواست نباید فروش یا کسر موجودی
    تکراری ایجاد کند.
-   **Auditability:** هر تغییر حساس ثبت شود و قابل ردیابی باشد.
-   **Least privilege:** هر Agent فقط ابزارها و دسترسی‌های لازم را داشته
    باشد.
-   **Human approval:** عملیات مخرب یا مالی حساس با تأیید کاربر انجام
    شوند.
-   **Offline-tolerant UI:** قطع اینترنت یا Provider، رابط و داده‌های
    کش‌شده را از کار نیندازد.
-   **Modular architecture:** ماژول‌ها مرز روشن و قرارداد API مشخص داشته
    باشند.
-   **No secrets in APK:** کلیدهای WordPress، Provider، Bot و Relay داخل
    APK قرار نگیرند.

------------------------------------------------------------------------

## 3. معماری کلان پیشنهادی

پیشنهاد پایه، یک **Modular Monolith** برای Backend است؛ نه
Microserviceهای متعدد از روز اول. در صورت رشد بار یا نیاز عملیاتی،
ماژول‌ها بعداً جدا می‌شوند.

``` text
┌──────────────────────────────────────────────────────────┐
│                    Android Application                   │
│              Kotlin + Jetpack Compose (RTL)               │
│                                                          │
│ Dashboard | Products | Inventory | Orders | Invoices     │
│ Customers | Messaging | Agent Chat | Settings            │
└────────────────────────────┬─────────────────────────────┘
                             │ HTTPS / WebSocket
┌────────────────────────────▼─────────────────────────────┐
│                    Backend API Gateway                   │
│                         Rust                              │
│                                                          │
│ Auth | API | Realtime | Webhooks | Jobs | Audit           │
│                                                          │
│ ┌───────────────┐ ┌──────────────┐ ┌───────────────────┐  │
│ │ Shop Domain   │ │ Inventory    │ │ Messaging         │  │
│ │ Products      │ │ Ledger       │ │ Telegram Adapter  │  │
│ │ Orders        │ │ Reservations │ │ Rubika Adapter    │  │
│ │ Customers     │ │ Reconciliation││ Bale Adapter      │  │
│ │ Invoices      │ │              │ │                   │  │
│ └───────────────┘ └──────────────┘ └───────────────────┘  │
│                                                          │
│ ┌────────────────────┐  ┌──────────────────────────────┐  │
│ │ Agent Gateway/Core │  │ Integration Layer            │  │
│ │ Sessions/Tasks     │  │ Woo REST / Webhooks / MCP     │  │
│ │ Approval/Policies  │  │ Provider Adapters / Relays    │  │
│ └──────────┬─────────┘  └──────────────────────────────┘  │
└─────────────┼────────────────────────────────────────────┘
              │ Internal RPC / HTTP
┌─────────────▼────────────────────────────────────────────┐
│               Agent Runtime / Tool Execution             │
│             TypeScript initially (recommended)           │
│                                                          │
│ Provider Manager | Model Router | Context | Tool Registry │
│ MCP Client | Skills | Shell/Filesystem | Agent Modes      │
└─────────────┬────────────────────────────────────────────┘
              │
      ┌───────┼──────────┬────────────┐
      │       │          │            │
   OpenCode  Custom    Other       MCP Servers
   Adapter   APIs      Providers   WordPress/etc.
```

### مرزبندی پیشنهادی زبان‌ها

  -----------------------------------------------------------------------
  بخش                     انتخاب پیشنهادی         دلیل
  ----------------------- ----------------------- -----------------------
  Android                 Kotlin + Jetpack        تجربه بومی، UI روان و
                          Compose                 دسترسی Android

  Backend Core            Rust                    API، امنیت، تراکنش،
                                                  Webhook، هم‌زمانی و مصرف
                                                  منابع

  Agent Runtime           TypeScript در فاز اول   اکوسیستم بالغ Agent و
                                                  استفاده مجدد از
                                                  پروژه‌های متن‌باز

  Database                PostgreSQL              تراکنش، قفل‌گذاری و داده
                                                  مرکزی

  Android cache           Room/SQLite             کش محلی و تجربه آفلاین

  Background Android      WorkManager             همگام‌سازی و اعلان‌های
                                                  زمان‌بندی‌شده

  Realtime                WebSocket/SSE           وضعیت Job و به‌روزرسانی
                                                  UI
  -----------------------------------------------------------------------

**تصمیم مهم:** Rust و TypeScript را فقط در صورت داشتن مرز روشن کنار هم
استفاده کنید. ارتباط آن‌ها باید از طریق قرارداد نسخه‌بندی‌شده HTTP/gRPC یا
صف داخلی باشد. اگر در نمونه اولیه هزینه نگهداری دو Runtime زیاد شد،
Agent Runtime را نیز می‌توان در Rust پیاده کرد؛ اما ابتدا نمونه‌های موجود
TypeScript و مجوزهایشان ارزیابی شوند.

------------------------------------------------------------------------

## 4. ساختار منو و صفحات Android

اپلیکیشن دارای Navigation Drawer (منوی همبرگری) باشد. صفحه اصلی خلاصه
وضعیت فروشگاه را نمایش دهد.

### 4.1 داشبورد

-   فروش امروز و بازه انتخابی
-   تعداد سفارش‌های جدید
-   سفارش‌های در انتظار پردازش
-   درآمد و در صورت وجود داده هزینه، سود ناخالص
-   محصولات کم‌موجود و ناموجود
-   آخرین تغییرات محصولات
-   آخرین تراکنش‌های انبار
-   وضعیت اتصال WordPress، پیام‌رسان‌ها، Backend و Providerها
-   هشدارهای مهم و وظایف نیازمند تأیید

### 4.2 محصولات

-   فهرست، جستجو و فیلتر محصولات
-   جستجو با نام، SKU، شناسه و دسته‌بندی
-   مشاهده جزئیات محصول
-   افزودن و ویرایش محصول
-   قیمت عادی و فروش ویژه
-   موجودی و وضعیت موجودی
-   تصاویر و گالری
-   دسته‌بندی، برچسب و توضیحات
-   وضعیت انتشار و پیش‌نویس
-   پشتیبانی از محصول ساده و متغیر (Variable)
-   تشخیص محصول تکراری پیش از ساخت

### 4.3 انبارداری

-   استعلام موجودی با SKU یا بارکد
-   ورود کالا
-   خروج کالا
-   اصلاح موجودی با دلیل
-   تاریخچه گردش کالا
-   محصولات کم‌موجود
-   انبارگردانی و ثبت اختلاف
-   ثبت خرید از تأمین‌کننده
-   رزرو موجودی سفارش‌ها
-   گزارش مغایرت موجودی سایت و دفتر کل

### 4.4 فروش و سفارش‌ها

-   سفارش‌های سایت
-   سفارش‌های ثبت‌شده دستی
-   سفارش‌های کانال‌های پیام‌رسان
-   جستجو و فیلتر سفارش
-   جزئیات مشتری و اقلام سفارش
-   تغییر وضعیت سفارش
-   ثبت فروش حضوری
-   لغو و مرجوعی با گردش معکوس موجودی
-   جلوگیری از ثبت سفارش تکراری

### 4.5 فاکتور دستی

-   انتخاب یا ایجاد مشتری
-   انتخاب محصول با جستجو یا اسکن
-   تعداد، قیمت، تخفیف و هزینه ارسال
-   محاسبه جمع کل
-   بررسی موجودی
-   ذخیره پیش‌نویس
-   ثبت نهایی سفارش در WooCommerce
-   تولید PDF
-   ارسال فاکتور در پیام‌رسان
-   ثبت وضعیت پرداخت و مانده حساب، در صورت نیاز کسب‌وکار

### 4.6 مشتریان

-   مشخصات و شماره تماس
-   سوابق سفارش
-   مجموع خرید
-   آخرین خرید
-   یادداشت داخلی
-   جستجو و ایجاد مشتری
-   رعایت حداقل‌سازی داده‌های شخصی و کنترل دسترسی

### 4.7 پیام‌رسان‌ها

-   تنظیم اتصال هر پیام‌رسان
-   وضعیت اتصال و آخرین خطا
-   پیام‌های ورودی و خروجی
-   مکالمات مشتریان
-   ارسال متن، تصویر محصول و فاکتور
-   اتصال پیام به مشتری و سفارش
-   تبدیل پیام واجد شرایط به پیش‌سفارش
-   مدیریت پاسخ‌های پیشنهادی AI و تأیید اپراتور

### 4.8 دستیار هوشمند

-   انتخاب Shop Agent، Developer Agent یا General Agent
-   تاریخچه نشست‌ها
-   نمایش ابزارهای اجراشده
-   نمایش خروجی، خطا و زمان اجرا
-   توقف وظیفه
-   تأیید یا رد عملیات
-   پیوست فایل و تصویر، در صورت پشتیبانی
-   نمایش وضعیت مدل و Provider

### 4.9 تنظیمات

-   WordPress / WooCommerce
-   MCP Servers
-   AI Providers و Models
-   مسیریابی مدل و Fallback
-   WireGuard
-   Relay Manager
-   پیام‌رسان‌ها
-   ابزارها و Skills
-   کاربران و سطح دسترسی
-   پشتیبان‌گیری، گزارش و امنیت

------------------------------------------------------------------------

## 5. طراحی Invisible AI و جریان‌های عملیاتی

قاعده اصلی: برای عملیات قطعی، مستقیم ابزار یا API فراخوانی شود؛ مدل
زبانی فقط در مواردی استفاده شود که فهم زبان طبیعی، تحلیل یا تصمیم‌گیری
لازم است.

### نمونه: استعلام موجودی

UI: 1. فیلد SKU یا بارکد. 2. دکمه «گرفتن موجودی». 3. حالت Loading. 4.
نمایش نام، SKU، موجودی، وضعیت، قیمت و زمان آخرین به‌روزرسانی.

جریان Backend:

``` text
Android UI
  -> GET /api/products/by-sku/{sku}
  -> Product Service
  -> WooCommerce API / Local Read Model
  -> Structured JSON
  -> Android UI
```

بدون فراخوانی LLM.

### نمونه‌های دیگر

  عملیات                        مسیر پیشنهادی                   AI لازم است؟
  ----------------------------- ------------------------------- ---------------
  استعلام SKU                   Product API                     خیر
  جستجوی محصول با فیلتر         Product API                     خیر
  تغییر قیمت از فرم             Product API + Approval Policy   خیر
  ورود کالا                     Inventory API                   خیر
  ثبت فاکتور                    Invoice/Order Service           خیر
  نمایش سفارش‌های امروز          Order API                       خیر
  تحلیل روند فروش               Agent + Analytics Tools         بله
  فهم دستور مبهم فارسی          Agent                           بله
  پیشنهاد سفارش به تأمین‌کننده   Agent + Inventory Data          بله، با تأیید
  پاسخ پیشنهادی به مشتری        Agent                           اختیاری

درخواست‌های فرم‌محور نباید بی‌دلیل به چت یا LLM تبدیل شوند. خروجی ابزارها
تا حد امکان JSON ساختاریافته باشد، نه متن آزاد.

------------------------------------------------------------------------

## 6. Harness و Agent System

Harness باید از Provider، ابزار، MCP Server و نوع Agent مستقل باشد.

### 6.1 حالت‌های Agent

**Shop Agent** - مدیریت محصولات و سفارش‌ها - انبار و فاکتور - مشتریان -
پیام‌رسان‌ها - گزارش و تحلیل فروش

**Developer Agent** - بررسی سورس پروژه - خواندن و ویرایش فایل - جستجوی
کد - اجرای Bash در محیط ایزوله - Git و مدیریت Branch - نصب وابستگی‌ها -
Build و Test - بررسی لاگ و خطا - کار با GitHub - تولید APK/AAB در محیط
Build مجاز

**General Agent** - تحقیق وب - خلاصه‌سازی اسناد - برنامه‌ریزی - کارهای
عمومی - استفاده از ابزارهای مجاز عمومی

هر Agent باید System Instructions، ابزارهای مجاز، Workspace، محدودیت‌ها و
سیاست تأیید جداگانه داشته باشد. یک Registry مشترک می‌تواند ابزارها را ثبت
کند، اما همه Agentها نباید به همه ابزارها دسترسی داشته باشند.

### 6.2 چرخه اجرای Agent

``` text
User Request
  -> Identify Agent / Session
  -> Load Context and Policies
  -> Select Provider and Model
  -> Build Tool Catalog
  -> Model Response
  -> Validate Tool Call
  -> Permission / Approval Check
  -> Execute Tool
  -> Return Structured Result
  -> Continue Agent Loop if needed
  -> Final Response
  -> Audit Log
```

موارد ضروری: - محدودیت تعداد دورهای Tool Call - Timeout و Cancellation -
Retry محدود و کنترل‌شده - مدیریت خطا و Fallback - ذخیره نشست و پیام‌ها -
ثبت مصرف و هزینه/سهمیه، در صورت دسترسی - جلوگیری از حلقه بی‌نهایت -
محدودیت Context و خلاصه‌سازی تاریخچه - امکان مشاهده و توقف Task - ادامه
Taskهای طولانی پس از بسته‌شدن صفحه

### 6.3 Tool Registry

هر ابزار باید Manifest استاندارد داشته باشد:

-   `name`
-   `description`
-   `input_schema`
-   `output_schema`
-   `category`
-   `required_permissions`
-   `risk_level`
-   `requires_approval`
-   `timeout`
-   `execution_target`
-   `version`

ابزارها باید قابل افزودن، فعال/غیرفعال‌کردن و محدودسازی بر اساس Agent
باشند.

### 6.4 ابزارهای Shop

``` text
products.search
products.get
products.create
products.update
products.update_price
products.update_stock
products.upload_image
products.manage_categories

inventory.get_stock
inventory.receive
inventory.issue
inventory.adjust
inventory.history
inventory.low_stock
inventory.audit
inventory.reconcile

orders.search
orders.get
orders.create
orders.update_status
orders.cancel
orders.refund

customers.search
customers.create
customers.history

invoices.calculate
invoices.create_draft
invoices.finalize
invoices.generate_pdf
invoices.send

messaging.telegram.send
messaging.rubika.send
messaging.bale.send
messaging.conversations.search
messaging.messages.receive
```

نام‌ها نمونه‌اند و باید با قرارداد واقعی سرویس‌ها هماهنگ شوند.

### 6.5 ابزارهای Developer

**Filesystem**

``` text
read_file
write_file
edit_file
list_files
search_files
grep
find_files
create_directory
```

**Terminal**

``` text
bash
execute_command
run_script
```

**Git**

``` text
git_status
git_diff
git_log
git_branch
git_checkout
git_commit
git_push
git_pull
```

**Build و Test**

``` text
cargo_check
cargo_build
cargo_test
npm_install
npm_test
gradle_build
gradle_test
android_build_apk
```

**تحقیق و GitHub**

``` text
web_search
fetch_url
github_search
github_read_file
github_clone
github_create_issue
```

این فهرست اولیه است؛ ابزارها باید از Registry و Adapterهای قابل توسعه
اضافه شوند.

### 6.6 ابزار Shell و محیط توسعه

Bash آزاد روی سرور اصلی ممنوع باشد. Developer Agent در Workspace ایزوله
اجرا شود:

-   کانتینر یا Sandbox جدا برای هر پروژه/کاربر
-   اجرای غیر Root
-   محدودیت CPU، RAM، Disk و زمان
-   محدودیت شبکه خروجی
-   Mount فقط مسیرهای مجاز
-   عدم دسترسی به فایل‌های Secret و دیتابیس Production
-   ثبت فرمان و خروجی
-   تأیید برای `git push`، Deploy، حذف گسترده و عملیات مخرب
-   امکان Snapshot یا Rollback قبل از تغییرات مهم

اتصال به Proot Debian گوشی می‌تواند در آینده به‌عنوان یک Remote Execution
Connector اضافه شود؛ اما نباید پیش‌نیاز اجرای Backend یا مدیریت فروشگاه
باشد.

------------------------------------------------------------------------

## 7. Provider Manager

بخش Provider باید از ابتدا قابل توسعه و مستقل از Harness باشد.

### 7.1 انواع Provider

-   OpenCode Adapter
-   OpenAI-compatible API
-   Providerهای دارای پروتکل اختصاصی
-   Endpoint محلی یا Self-hosted، در صورت نیاز

برای OpenCode Free نباید فرض شود که تمام مدل‌ها از یک API عمومی و پایدار
پشتیبانی می‌کنند. Adapter باید با روش رسمی و مجاز همان سرویس کار کند و
خطاهای محدودیت، احراز هویت، سهمیه و IP را شفاف گزارش دهد.

### 7.2 فیلدهای Custom Provider

-   نام نمایشی
-   نوع پروتکل
-   Base URL
-   API Key یا روش احراز هویت
-   Model ID
-   Custom Headers
-   پارامترهای مدل، مانند temperature و max tokens در صورت پشتیبانی
-   Timeout
-   Network Route
-   وضعیت فعال/غیرفعال
-   دکمه Test Connection
-   قابلیت دریافت فهرست مدل‌ها، در صورت پشتیبانی

کلیدها باید در Secret Store سمت سرور رمزگذاری شوند. در Android فقط شناسه
Provider و تنظیمات غیرمحرمانه نمایش داده شوند.

### 7.3 Model Routing

امکان انتخاب Provider/Model بر اساس نوع کار:

  نوع وظیفه         Provider/Model
  ----------------- ------------------
  Shop Agent        انتخاب مدیر
  Developer Agent   انتخاب مدیر
  تحلیل پیچیده      مدل قوی‌تر
  کار سبک           مدل کم‌هزینه‌تر
  Fallback          Provider جایگزین

Fallback فقط برای خطاهای قابل بازیابی انجام شود. برای خطای احراز هویت یا
سیاست مسدودکننده، Retry کورکورانه مناسب نیست. وضعیت و علت انتخاب مدل در
لاگ ثبت شود.

### 7.4 تنظیمات UI

-   افزودن Provider
-   ویرایش و حذف
-   تست اتصال
-   دریافت مدل‌ها
-   انتخاب مدل پیش‌فرض
-   تعیین مدل برای هر Agent
-   تعیین Fallback
-   مشاهده آخرین خطا و زمان پاسخ
-   انتخاب Network Route

------------------------------------------------------------------------

## 8. شبکه، WireGuard و Relay

هدف، امکان انتخاب مسیر شبکه برای Providerهایی است که از شبکه فعلی قابل
دسترسی نیستند. این قابلیت نباید به‌عنوان تضمین دورزدن محدودیت‌های سرویس‌ها
طراحی شود؛ مقصد ممکن است IP، هویت کلاینت، منطقه یا شرایط استفاده خاصی را
الزام کند.

### 8.1 WireGuard

-   اتصال و قطع تونل از داخل اپ با مجوز و API رسمی Android VPN.
-   استفاده از Android `VpnService` و کتابخانه/پیاده‌سازی معتبر
    WireGuard.
-   Import یا Provision امن پروفایل.
-   نمایش وضعیت، خطا و آخرین اتصال.
-   مدیریت DNS و Kill Switch در صورت نیاز.
-   عدم ذخیره Private Key در Log یا تنظیمات قابل خروجی.
-   توضیح شفاف مجوز VPN به کاربر.

**Split Tunneling:** اگر پیاده‌سازی و سیاست شبکه اجازه دهد، مسیر
Providerها از تونل عبور کند و ارتباط با فروشگاه یا سرویس‌های دیگر مستقیم
باقی بماند. توجه شود که Split Tunneling اپلیکیشن Android و مسیریابی
درخواست‌های Backend دو موضوع جدا هستند.

### 8.2 Relay Manager

مسیرهای قابل انتخاب: - Direct - WireGuard route - Cloudflare Worker
Relay - Vercel Relay - Custom HTTPS Relay

Relay صرفاً HTTP proxy/forwarder است و VPN کامل نیست. Worker یا
Serverless Function برای درخواست‌های کوتاه و stateless مناسب‌تر است؛ برای
کارهای طولانی Agent، صف، WebSocket پایدار یا پردازش سنگین باید از
Backend دائمی استفاده شود.

### 8.3 الزامات امنیت Relay

-   احراز هویت بین اپ و Relay
-   امضای درخواست یا توکن کوتاه‌عمر
-   Allowlist مقصدها برای جلوگیری از Open Proxy و SSRF
-   محدودیت اندازه Body و نرخ درخواست
-   حذف Headerهای حساس غیرضروری
-   عدم ثبت API Key و محتوای حساس در Log
-   Timeout و محدودیت حجم پاسخ
-   جلوگیری از سوءاستفاده از Relay
-   عدم جعل IP یا Header برای دورزدن سیاست Provider

### 8.4 انتخاب مسیر برای هر Provider

نمونه:

``` text
Provider A -> Direct
Provider B -> WireGuard
Provider C -> Cloudflare Relay
Provider D -> Custom Relay
```

WordPress و پیام‌رسان‌ها نیز می‌توانند Route مستقل داشته باشند، اما پیش‌فرض
باید ساده و مستقیم باشد.

------------------------------------------------------------------------

## 9. WordPress و WooCommerce Integration

### 9.1 روش‌های اتصال

سه لایه در نظر گرفته شود:

1.  **WooCommerce REST API:** عملیات قطعی و ساختاریافته، مخصوصاً CRUD
    محصولات و سفارش‌ها.
2.  **Webhooks:** دریافت رویدادهای ایجاد/ویرایش سفارش و محصول.
3.  **MCP:** در اختیار گذاشتن قابلیت‌های فروشگاه برای Agent از طریق
    ابزارهای استاندارد.

MCP نباید تنها مسیر عملیات اپ باشد. UIهای فرم‌محور باید از Backend Domain
API استفاده کنند؛ Agent می‌تواند از Tool Registry و MCP استفاده کند. در
صورت وجود MCP رسمی/معتبر، قابلیت‌ها و مجوزهای آن بررسی و از دوباره‌کاری
جلوگیری شود.

### 9.2 Webhookها

رویدادهای موردنیاز: - Product created/updated/deleted - Order
created/updated/deleted - Customer events در صورت نیاز - Refund events
در صورت پشتیبانی

الزامات: - اعتبارسنجی امضا/Secret وب‌هوک - Idempotency - ذخیره رویداد خام
و نتیجه پردازش - Retry و Dead-letter handling - جلوگیری از پردازش
دوباره - پایش تأخیر همگام‌سازی

### 9.3 همگام‌سازی

WooCommerce مرجع سفارش‌های آنلاین و سیستم Inventory Ledger مرجع گردش
موجودی یکپارچه باشد. اگر فروشگاه فعلی WooCommerce را مرجع موجودی سایت
می‌داند، باید سیاست همگام‌سازی و reconciliation دقیق تعریف شود؛ نباید دو
سیستم بدون قرارداد هم‌زمان موجودی را کم کنند.

------------------------------------------------------------------------

## 10. طراحی سیستم انبارداری

این بخش از مهم‌ترین اجزای محصول است.

### 10.1 Inventory Ledger

به‌جای نگهداری فقط یک عدد موجودی، هر تغییر به‌صورت تراکنش ثبت شود.

فیلدهای پیشنهادی: - شناسه تراکنش - Product ID و Variation ID - SKU -
مقدار تغییر (مثبت/منفی) - نوع رویداد - منبع (WooCommerce، فروش حضوری،
Telegram، Rubika، Bale، خرید، اصلاح، مرجوعی) - شناسه سفارش/فاکتور
مرتبط - کاربر یا Agent اجراکننده - دلیل - زمان - Idempotency Key

### 10.2 رویدادهای انبار

-   Opening Balance
-   Purchase/Receive
-   Sale/Issue
-   Reservation
-   Reservation Release
-   Adjustment
-   Return
-   Damaged/Lost
-   Stocktake Correction

### 10.3 جلوگیری از دوبار کسر موجودی

-   ایجاد سفارش در WooCommerce ممکن است خودش موجودی را کم کند.
-   اپ نباید پس از آن همان فروش را دوباره از WooCommerce کم کند.
-   هر سفارش و رویداد خارجی باید شناسه یکتا داشته باشد.
-   تراکنش‌ها باید idempotent باشند.
-   برای فروش هم‌زمان، از قفل/تراکنش دیتابیس و رزرو موجودی استفاده شود.
-   عملیات جبرانی برای خطای نیمه‌کاره تعریف شود.
-   وضعیت سفارش و رویداد موجودی باید قابل تطبیق باشد.

### 10.4 سناریوهای فروش

-   فروش سایت: Webhook سفارش دریافت شود؛ وضعیت پرداخت/سفارش و سیاست کاهش
    موجودی WooCommerce بررسی شود.
-   فروش حضوری: سفارش از طریق سرویس مرکزی ایجاد شود و فقط یک بار موجودی
    کاهش یابد.
-   فروش پیام‌رسان: ابتدا پیش‌سفارش؛ پس از تأیید مشتری/اپراتور و رزرو
    موفق، سفارش نهایی شود.
-   مرجوعی: رویداد Return ثبت و مقدار موجودی بر اساس وضعیت کالای برگشتی
    تعیین شود.
-   خرید: رسید کالا ثبت و موجودی افزایش یابد.

### 10.5 محصول متغیر

برای محصولات Variable، موجودی ممکن است در سطح والد یا Variation مدیریت
شود. تمام ابزارها باید Product ID، Variation ID و SKU را درست مدیریت
کنند. SKU باید یکتا یا مطابق سیاست فروشگاه کنترل شود.

------------------------------------------------------------------------

## 11. پیام‌رسان‌ها

برای هر پیام‌رسان Adapter مستقل تعریف شود:

``` text
MessagingProvider
  - send_text()
  - send_image()
  - send_document()
  - receive_updates()
  - verify_webhook()
  - get_capabilities()
```

Adapterهای جدا: - Telegram - Rubika - Bale

قبل از توسعه، مستندات رسمی و امکانات واقعی API هر پیام‌رسان بررسی شود؛ از
جمله Bot API، Webhook یا Polling، ارسال فایل، محدودیت نرخ، مجوزها و
شرایط استفاده. قابلیت‌های سه پیام‌رسان الزاماً یکسان نیستند.

### قابلیت‌ها

-   ارسال پیام و تصویر محصول
-   ارسال PDF فاکتور
-   دریافت پیام
-   اتصال مکالمه به مشتری
-   اطلاع‌رسانی سفارش
-   ثبت درخواست خرید
-   پاسخ پیشنهادی Agent
-   تأیید اپراتور پیش از ارسال پاسخ حساس
-   جلوگیری از ارسال تکراری

### سیاست پاسخ خودکار

-   پاسخ اطلاعات عمومی محصول می‌تواند خودکار باشد، اگر اطلاعات معتبر و
    به‌روز باشد.
-   تخفیف، وعده موجودی، تغییر سفارش، ثبت خرید و عملیات مالی نیازمند
    سیاست و در موارد لازم تأیید باشند.
-   پیام ورودی به‌تنهایی نباید بدون تأیید کافی به سفارش قطعی تبدیل شود.

------------------------------------------------------------------------

## 12. دیتابیس و مدل داده اولیه

PostgreSQL دیتابیس مرکزی باشد. طرح نهایی پس از تحلیل نیازهای چندکاربره و
چندانباره تکمیل شود.

جداول پیشنهادی:

``` text
users
roles
permissions
user_sessions

stores
store_connections
woocommerce_webhook_events
sync_jobs

products
product_variations
product_cache
categories

inventory_locations
inventory_ledger
inventory_reservations
inventory_snapshots
stocktake_sessions
stocktake_items
suppliers
purchase_receipts
purchase_receipt_items

customers
orders
order_items
invoices
invoice_items
payments

messaging_accounts
messaging_conversations
messaging_messages
messaging_webhook_events

ai_providers
ai_models
agent_profiles
agent_sessions
agent_messages
agent_tasks
agent_tool_calls
tool_definitions
mcp_servers
skills
approvals
audit_logs

network_routes
relay_configs
vpn_profiles_metadata
background_jobs
```

نکات: - داده‌های حساس و Secretها جدا و رمزگذاری‌شده نگهداری شوند. - برای
مبلغ پول، نوع عددی دقیق مانند integer در کوچک‌ترین واحد پولی انتخاب شود؛
تبدیل تومان/ریال در لایه نمایش و تنظیمات فروشگاه صریح باشد. - زمان‌ها در
دیتابیس UTC ذخیره و در UI به منطقه زمانی انتخاب‌شده نمایش داده شوند. -
حذف داده‌های مالی و انبار به‌صورت Hard Delete انجام نشود؛ رویداد اصلاحی یا
وضعیت لغو ثبت شود. - داده‌های کش‌شده از WooCommerce با زمان آخرین Sync
نمایش داده شوند.

------------------------------------------------------------------------

## 13. APIهای داخلی پیشنهادی

نمونه مسیرها؛ قرارداد نهایی باید OpenAPI داشته باشد.

``` text
GET    /api/dashboard/summary

GET    /api/products
GET    /api/products/by-sku/{sku}
GET    /api/products/{id}
POST   /api/products
PATCH  /api/products/{id}

GET    /api/inventory/stock
POST   /api/inventory/receipts
POST   /api/inventory/issues
POST   /api/inventory/adjustments
GET    /api/inventory/ledger
GET    /api/inventory/low-stock

GET    /api/orders
GET    /api/orders/{id}
POST   /api/orders/manual
PATCH  /api/orders/{id}/status

POST   /api/invoices/drafts
POST   /api/invoices/{id}/finalize
GET    /api/invoices/{id}/pdf

GET    /api/customers
POST   /api/customers

GET    /api/messaging/accounts
POST   /api/messaging/{provider}/send
GET    /api/messaging/conversations

GET    /api/agents
POST   /api/agents/sessions
POST   /api/agents/sessions/{id}/messages
GET    /api/agents/tasks/{id}
POST   /api/agents/tasks/{id}/cancel

GET    /api/providers
POST   /api/providers
POST   /api/providers/{id}/test
GET    /api/providers/{id}/models

GET    /api/tools
POST   /api/mcp/servers
GET    /api/network/routes
```

برای عملیات نوشتنی: - Idempotency-Key - شناسه درخواست - اعتبارسنجی
ورودی - مجوز - Audit Log - پاسخ خطای ساختاریافته - نسخه API

------------------------------------------------------------------------

## 14. امنیت، مجوزها و تأیید

### نقش‌های پیشنهادی

-   Owner/Admin
-   Manager
-   Inventory Operator
-   Sales Operator
-   Read-only
-   Developer

### سطح خطر ابزارها

  سطح                   نمونه                            سیاست
  --------------------- -------------------------------- ----------------------
  Read                  خواندن محصول/موجودی              بدون تأیید، با مجوز
  Low-risk write        یادداشت داخلی                    طبق نقش
  Medium-risk           تغییر قیمت/موجودی                تأیید یا محدودیت نقش
  High-risk             حذف محصول، Refund، ارسال انبوه   تأیید صریح
  Developer-sensitive   حذف گسترده، Push، Deploy         تأیید و Sandbox

تأیید باید به عملیات مشخص، پارامترها و نتیجه مورد انتظار متصل باشد؛
تأیید کلی و نامحدود مناسب نیست.

### امنیت پایه

-   TLS برای تمام ارتباطات
-   رمزگذاری Secretها در حالت سکون
-   چرخش Token و امکان Revocation
-   عدم ثبت Secret در Log
-   Rate limiting
-   محافظت CSRF در مسیرهای مربوط
-   اعتبارسنجی Webhook
-   RBAC
-   Audit Log غیرقابل‌دستکاری توسط Agent
-   Backup و تست بازیابی
-   محدودیت CORS و مقصدهای خروجی
-   محافظت SSRF
-   جداسازی محیط Production و Development

------------------------------------------------------------------------

## 15. پروژه‌های متن‌باز و استفاده مجدد

هدف، استفاده مجدد از پروژه‌های معتبر است؛ نه بازنویسی بی‌دلیل.

برای هر پروژه پیش از ادغام بررسی شود: 1. آخرین وضعیت نگهداری و Release
2. زبان و وابستگی‌ها 3. مجوز نرم‌افزار (License) 4. امنیت و گزارش
آسیب‌پذیری 5. امکان استفاده به‌صورت Library، Service یا Adapter 6. سازگاری
با Android/Rust/TypeScript 7. اندازه و پیچیدگی وابستگی 8. کیفیت تست‌ها و
مستندات 9. میزان وابستگی به سرویس ثالث

### دسته‌های قابل بررسی

-   Agent Harness / Tool Calling
-   MCP SDK و MCP Servers
-   WooCommerce/WordPress integration
-   Telegram Bot API libraries
-   Rubika و Bale SDK/API wrappers
-   WireGuard Android embedding
-   PDF generation
-   Barcode scanning
-   Android UI components
-   Sandboxed command execution
-   GitHub integration

**قاعده:** هیچ پروژه‌ای فقط به دلیل تعداد ستاره GitHub وارد محصول نشود.
ابتدا Proof of Concept و بررسی مجوز و امنیت انجام شود.

------------------------------------------------------------------------

## 16. تجربه کاربری و طراحی بصری

-   طراحی ساده، سریع و کاربردی؛ نه داشبورد شلوغ.
-   فارسی و RTL از ابتدا در Design System لحاظ شود.
-   اعداد، تاریخ، واحد پول و وزن بر اساس تنظیمات فروشگاه نمایش داده
    شوند.
-   عملیات پرتکرار با یک تا سه اقدام قابل انجام باشند.
-   فرم‌ها اعتبارسنجی روشن و خطاهای قابل فهم داشته باشند.
-   وضعیت Loading، Empty، Offline، Error و Success برای هر صفحه طراحی
    شود.
-   دکمه‌های عملیات خطرناک از عملیات عادی متمایز باشند.
-   صفحه نتیجه استعلام موجودی باید بدون متن اضافی Agent، داده را مستقیم
    نمایش دهد.
-   قابلیت جستجوی سراسری برای محصول، سفارش، مشتری و SKU.
-   دسترسی سریع به اسکن بارکد.
-   اعلان‌ها قابل تنظیم و دسته‌بندی باشند.

### نمونه صفحه استعلام موجودی

``` text
مدیریت انبار

SKU / بارکد
[ HN-1025                    ]

[ دریافت موجودی ]

نتیجه:
نام محصول: روسری طرح بهار
SKU: HN-1025
موجودی قابل فروش: 12
موجودی رزروشده: 2
قیمت: ...
وضعیت: موجود
آخرین همگام‌سازی: همین الان
```

------------------------------------------------------------------------

## 17. فازبندی توسعه

توسعه باید مرحله‌ای باشد و هر فاز خروجی قابل آزمایش داشته باشد.

### فاز صفر: تحلیل و تصمیم‌های محصول

خروجی: - سند نیازمندی‌ها - User Flow - معماری نهایی - قراردادهای API -
فهرست ابزارها - بررسی پروژه‌های متن‌باز - مدل داده - سیاست امنیت و مجوز

### فاز یک: زیرساخت و اتصال فروشگاه

-   ساخت Backend Rust
-   Authentication و RBAC
-   PostgreSQL و Migration
-   اتصال WooCommerce REST API
-   تست خواندن محصولات و سفارش‌ها
-   Webhook Receiver
-   Android shell و Navigation Drawer
-   داشبورد اولیه

**معیار پذیرش:** اتصال امن و پایدار به فروشگاه و نمایش صحیح محصولات و
سفارش‌ها.

### فاز دو: مدیریت عملیاتی

-   جستجو و مشاهده محصول
-   افزودن و ویرایش محصول
-   استعلام SKU
-   مدیریت سفارش
-   فاکتور دستی
-   Inventory Ledger
-   Idempotency و جلوگیری از دوبار کسر موجودی
-   کش محلی و Sync

**معیار پذیرش:** عملیات پایه بدون AI و بدون چت کار کنند.

### فاز سه: پیام‌رسان‌ها

-   Adapter تلگرام
-   بررسی و پیاده‌سازی Adapter روبیکا
-   بررسی و پیاده‌سازی Adapter بله
-   دریافت و ارسال پیام
-   ارسال تصویر و PDF در صورت پشتیبانی
-   اتصال مکالمه به مشتری
-   تست Webhook/Polling و جلوگیری از پیام تکراری

**معیار پذیرش:** هر کانال مستقل قابل اتصال، تست و غیرفعال‌سازی باشد.

### فاز چهار: Harness و Provider Manager

-   Agent Runtime
-   Session و Context
-   Custom Provider
-   OpenCode Adapter
-   Model Routing و Fallback
-   Tool Registry
-   MCP Client
-   Approval Manager
-   Agent Chat UI

**معیار پذیرش:** حداقل Shop Agent بتواند ابزارهای Read را اجرا کند و
نتیجه ساختاریافته بدهد.

### فاز پنج: Developer Agent

-   Workspace ایزوله
-   Filesystem tools
-   Bash tool
-   Git tools
-   Build/Test tools
-   GitHub integration
-   مشاهده لاگ و خروجی
-   تأیید فرمان‌های حساس

**معیار پذیرش:** Agent بتواند یک پروژه آزمایشی را در Sandbox بخواند،
تغییر دهد، تست و Build کند، بدون دسترسی به Secretها یا Production.

### فاز شش: شبکه و Relay

-   WireGuard Android
-   مدیریت پروفایل و وضعیت تونل
-   Route Manager
-   Cloudflare Relay
-   Vercel Relay
-   Custom Relay
-   تست مسیر برای هر Provider
-   کنترل امنیت و محدودیت‌ها

**معیار پذیرش:** کاربر بتواند مسیر اتصال هر Provider را انتخاب و اتصال
را تست کند؛ بدون ادعای تضمین دسترسی به سرویس‌هایی که سیاست یا محدودیت
شبکه دارند.

### فاز هفت: قابلیت‌های پیشرفته

-   اسکن بارکد
-   خرید و تأمین‌کننده
-   چند انبار
-   انبارگردانی
-   گزارش سود
-   پیشنهاد خرید مجدد
-   Skills Manager
-   Agentهای متعدد
-   اتوماسیون‌های زمان‌بندی‌شده
-   اعلان هوشمند

------------------------------------------------------------------------

## 18. تست و معیارهای کیفیت

### تست Backend

-   Unit Test برای منطق انبار و سفارش
-   Integration Test با PostgreSQL
-   Mock/Test Server برای WooCommerce
-   Webhook signature tests
-   Idempotency tests
-   Concurrent sale tests
-   Retry و timeout tests
-   Permission tests

### تست Android

-   UI tests برای فرم‌های اصلی
-   RTL و اندازه فونت
-   حالت اینترنت ضعیف
-   قطع و وصل شدن Backend
-   WorkManager retry
-   VPN permission lifecycle
-   مدیریت Session و Token

### تست Agent

-   Tool schema validation
-   Tool permission enforcement
-   Prompt injection tests
-   خروجی نامعتبر مدل
-   Tool timeout
-   Loop detection
-   Approval bypass tests
-   Secret leakage tests
-   Provider failure و fallback

### سناریوی بحرانی انبار

دو فروش هم‌زمان برای آخرین عدد موجودی اجرا شود. فقط یکی باید موفق به
رزرو/فروش شود و موجودی منفی یا فروش تکراری ایجاد نشود.

------------------------------------------------------------------------

## 19. تصمیم‌های باز برای تکمیل سند

این موارد پیش از شروع پیاده‌سازی باید نهایی شوند:

1.  **محل Backend:** VPS شخصی، سرور مدیریت‌شده یا ترکیبی؟
2.  **محل Developer Workspace:** VPS ایزوله، ماشین Build جداگانه یا
    اتصال اختیاری به Proot Debian؟
3.  **موجودی مرجع:** WooCommerce به‌عنوان مرجع موجودی یا Inventory
    Service مرکزی با Sync دوطرفه؟
4.  **تعداد انبار:** یک انبار در نسخه اول یا پشتیبانی چند انبار از
    ابتدا؟
5.  **واحد پول:** تومان، ریال یا قابل تنظیم؟
6.  **تاریخ:** شمسی در UI و UTC در Backend؟
7.  **پیام‌رسان‌ها:** ربات‌های اختصاصی متعلق به فروشگاه یا اتصال به حساب‌های
    شخصی؟ قابلیت API هر سرویس باید بررسی شود.
8.  **Providerهای اولیه:** کدام سرویس‌ها و پروتکل‌ها در نسخه اول پشتیبانی
    شوند؟
9.  **OpenCode:** روش اتصال مجاز و پایدار، مدل‌های در دسترس و سیاست سهمیه
    چگونه مدیریت شوند؟
10. **کاربران:** فقط مالک یا چند کاربر با نقش‌های متفاوت؟
11. **فاکتور:** فاکتور داخلی فروشگاه یا نیازمند قالب/الزامات رسمی خاص؟
12. **انتشار:** APK مستقیم، Google Play یا هر دو؟
13. **پشتیبان‌گیری:** محل و سیاست Backup دیتابیس و فایل‌ها؟
14. **چت Agent:** آیا فایل، تصویر، صوت و پیوست در نسخه اول لازم است؟
15. **اتوماسیون:** کدام کارها مجازند بدون تأیید و در پس‌زمینه اجرا شوند؟

------------------------------------------------------------------------

## 20. منابع فنی رسمی برای شروع بررسی

منابع زیر نقطه شروع تحقیق هستند؛ نسخه، API و وضعیت فعلی هر پروژه در زمان
توسعه دوباره بررسی شود.

### Android

-   Kotlin: https://kotlinlang.org/
-   Jetpack Compose: https://developer.android.com/compose
-   WorkManager:
    https://developer.android.com/topic/libraries/architecture/workmanager
-   Android VpnService:
    https://developer.android.com/reference/android/net/VpnService

### Rust

-   Axum: https://github.com/tokio-rs/axum
-   Tokio: https://github.com/tokio-rs/tokio
-   SQLx: https://github.com/launchbadge/sqlx
-   Serde: https://serde.rs/
-   Reqwest: https://github.com/seanmonstar/reqwest

### MCP و Agent

-   MCP Specification: https://modelcontextprotocol.io/
-   Rust MCP SDK: https://github.com/modelcontextprotocol/rust-sdk
-   OpenCode: https://opencode.ai/
-   OpenCode Documentation: https://opencode.ai/docs/

### WooCommerce و WordPress

-   WooCommerce REST API:
    https://woocommerce.github.io/woocommerce-rest-api-docs/
-   WooCommerce Developer Docs: https://developer.woocommerce.com/
-   WooCommerce Webhooks:
    https://developer.woocommerce.com/docs/apis/rest-api/v2/webhooks/
-   WordPress REST API: https://developer.wordpress.org/rest-api/

### شبکه

-   WireGuard: https://www.wireguard.com/
-   WireGuard Android Embedding: https://www.wireguard.com/embedding/
-   Cloudflare Workers Limits:
    https://developers.cloudflare.com/workers/platform/limits/
-   Vercel Documentation: https://vercel.com/docs

### پیام‌رسان

-   Telegram Bot API: https://core.telegram.org/bots/api
-   برای روبیکا و بله، مستندات رسمی و شرایط API در زمان شروع فاز
    پیام‌رسان بررسی شود.

------------------------------------------------------------------------

## 21. تعریف موفقیت محصول

نسخه قابل استفاده زمانی آماده است که:

-   مدیر بتواند بدون ورود به داشبورد موبایلی WordPress، محصولات و
    سفارش‌ها را مدیریت کند.
-   استعلام موجودی با SKU سریع و بدون فراخوانی مدل انجام شود.
-   فروش سایت و فروش خارج از سایت باعث مغایرت یا دوبار کسر موجودی نشود.
-   فاکتور دستی به‌صورت کنترل‌شده به سفارش تبدیل شود.
-   پیام‌رسان‌های پشتیبانی‌شده به یک سیستم واحد متصل باشند.
-   Provider سفارشی قابل تعریف و تست باشد.
-   کاربر بتواند برای هر Provider مسیر شبکه انتخاب کند.
-   چت Shop Agent و Developer Agent وجود داشته باشد.
-   Developer Agent ابزارهای فایل، Bash، Git و Build را در Sandbox اجرا
    کند.
-   همه عملیات حساس مجوز، تأیید و Audit Log داشته باشند.
-   خرابی AI، VPN یا Relay عملیات پایه فروشگاه را متوقف نکند.

------------------------------------------------------------------------

## 22. دستورالعمل پیشنهادی برای شروع کار تیم/ایجنت توسعه

پیش از نوشتن کد، از ایجنت توسعه بخواهید:

1.  این سند را کامل بخواند و نیازمندی‌ها را به Functional و
    Non-functional تقسیم کند.
2.  ابهام‌ها و تصمیم‌های باز را فهرست کند؛ هیچ تصمیم مهمی را بی‌اجازه فرض
    نکند.
3.  پروژه‌های متن‌باز مرتبط را پیدا و از نظر License، امنیت، نگهداری و
    قابلیت ادغام ارزیابی کند.
4.  معماری پیشنهادی را با نمودار جریان داده و مرز ماژول‌ها تکمیل کند.
5.  Schema دیتابیس و OpenAPI اولیه را طراحی کند.
6.  برای موجودی، سفارش و Idempotency سناریوهای هم‌زمانی را طراحی و
    تست‌پذیر کند.
7.  یک MVP کوچک و قابل اجرا تعریف کند.
8.  پس از تأیید طرح، فاز اول را پیاده‌سازی کند.
9.  در پایان هر فاز تست‌ها، محدودیت‌ها، فایل‌های تغییرکرده و نحوه اجرا را
    گزارش دهد.
10. بدون تأیید، Secret واقعی، اطلاعات Production، عملیات مخرب یا Deploy
    انجام ندهد.

**اصل نهایی:** اول سیستم قابل اتکا برای مدیریت فروشگاه ساخته شود؛ سپس
Harness و ابزارهای Agent به آن اضافه شوند. AI باید توانایی محصول را
افزایش دهد، نه اینکه به نقطه شکست کل سیستم تبدیل شود.
