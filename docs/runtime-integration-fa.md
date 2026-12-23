# یکپارچه‌سازی Runtime رسمی KMP Agent Runtime

## وضعیت

- **Runtime رسمی** (`NoHarry/android-agent-runtime`، MIT، commit بررسی‌شده `273c816`) هنوز در اپ به‌صورت وابستگی واقعی وجود ندارد.
- در اپ یک **Harness اختصاصی** (`agent/AgentLoop.kt`، `ProviderClient.kt`، `ToolExecutor`) اجرا می‌شود که همین قراردادهای Runtime را پوشش می‌دهد: حلقه Agent، Tool Call، Approval، Session، MCP.
- مرز `AgentRuntimePort` (`agent/runtime/AgentRuntimePort.kt`) اضافه شد تا UI و دامنه به موتور خاص وابسته نباشند:
  - `AgentRuntimePort` با `runTurn(TurnRequest, TurnSink)` و `cancel()`
  - `LocalHarnessRuntime` پیاده‌سازی فعلی روی Harness موجود
  - Adapter آیندهٔ `KmpAgentRuntime` بدون تغییر Featureها جای آن می‌نشیند

## چرا هنوز ادغام نشده

نسخه `1.0.0-SNAPSHOT` مخزن Runtime به این‌ها نیاز دارد:

- AGP **9.4.1**
- Kotlin **2.4.21**
- Gradle **9.x**
- compileSdk 36 (نمونه) و minSdk 26

پروژه ما روی AGP 8.7.3 / Kotlin 2.1.0 / Gradle 8.13 است. طبق راهنما اگر قابلیت موردنیاز سازگار نبود، آن را جعل نمی‌کنیم؛ محدودیت را مستند و راه‌حل مستقل پیشنهاد می‌دهیم.

## مسیر اجرا (پیشنهاد)

1. **Track A - ارتقای Toolchain پروژه:** AGP 9.x، Kotlin 2.4.x، Gradle 9.x؛ سپس `includeBuild` با commit پین‌شده و Adapter روی `AgentRuntimePort`. ریسک: تغییر زیاد در بیلد، پلاگین‌های Compose و KSP باید بررسی شوند.
2. **Track B - Maven Central:** وقتی `1.0.0` منتشر شد، نسخه پایدار مصرف شود (بعد از `0.6.1` قدیمی که MCP/Approval جدید را ندارد).
3. **Track C - نگه‌داشتن Harness فعلی:** ادامهٔ محصول با موتور خودمان؛ Runtime رسمی به‌عنوان Fallback/جایگزین اختیاری.

## معیار پذیرش ادغام واقعی (طبق راهنما)

- Build نمونه Android Runtime روی دستگاه واقعی
- اتصال به یک Provider API و اجرای Agent
- ثبت Tool ساده و اجرای Tool Calling
- Streaming پاسخ
- ذخیره و بازیابی Session پس از بستن/باز کردن اپ
- تست Approval و Interrupt
- اتصال یک MCP Server
- اندازه‌گیری: Cold Start، RAM در Streaming/Tool Calling، رفتار Background، بازیابی پس از Force Stop

## هشدارها

- APIهای App Server/Protocol در Runtime رسمی آزمایشی‌اند.
- `.flog` فرمت پایدار اعلام‌شده است، اما API Kotlin ممکن است بین نسخه‌ها تغییر کند.
- قبل از مهاجرت، Sessionهای فعلی (Room) باید Export/Import شوند.

## پچ ورودی تصویر (273c816)

**مشکل (در commit پین‌شدهٔ 273c816):** تصویرهای کاربر (`InputPart.Image`) عملاً دور ریخته می‌شوند: `TurnAdmission.extractInputText` فقط `InputPart.Text` را نگه می‌دارد، `KernelEvent.TurnStarted` فیلد تصویری ندارد، و `SessionProjector` پیام کاربر را بدون تصویر (`ModelMessage.images`) بازسازی می‌کند؛ در حالی که لایهٔ wire (OpenAI) از قبل `ModelMessage.images` را به‌صورت `image_url` (data URL) سریال می‌کند.

**راه‌حل موقت:** پچ `runtime-patches/0001-image-input.patch` که CI بعد از clone کردن runtime اعمال می‌کند (`git apply --check` سپس `git apply`؛ شکست = توقف build). این پچ حداقلی است و فقط مسیر سازگار با OpenAI را هدف می‌گیرد: بایت‌های تصویر به‌صورت blobِ content-addressed در storeٔ سشن منتشر می‌شوند و ref آن‌ها (`SessionAttachmentRef`: sha256/mediaType/byteSize/logicalName) داخل `TurnStarted` ذخیره می‌شود؛ digest پذیرش نوبت sha256+mime تصویر را هم شامل می‌شود؛ projector blobها را می‌خواند و `ModelMessage(role="user", images=...)` می‌سازد. API عمومی (`InputPart.Image`/`TurnInput`) تغییر نمی‌کند، پس کد اپ (`KmpAgentRuntime`) نیازی به تغییر ندارد.

**به‌روزرسانی هنگام تغییر `RUNTIME_SHA`:** runtime جدید را در یک کپی تمیز clone کن، `git apply --check/apply` پچ را امتحان کن. اگر conflict خورد: با `git apply -3` یا rebase دستی رفع کن، سپس diff جدید را جایگزین `runtime-patches/0001-image-input.patch` کن و دوباره `--check` بگیر. اگر upstream خودش پشتیبانی تصویر را اضافه کرد، پچ و گام CI را حذف کن (این بخش را هم به‌روز کن).
