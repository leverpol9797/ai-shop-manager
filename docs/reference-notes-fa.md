# یادداشت‌های بررسی پروژه‌های مرجع (read-only)

تاریخ بررسی: 2026-12-21 · Commitها: runtime `273c816`، DSHBox `e999c89`، Tarkh `512960f`، Rakh `730bc5f`، Xal `8417a0f`، PalmClaw `75a42ae`

> هیچ کدی از این پروژه‌ها کپی نشده است. موارد زیر الگو/مشاهده است، نه انتقال کد.

## KMP Agent Runtime (MIT) — مصرف مستقیم

- قراردادها: `AgentRuntime`، `AgentSession`، `TurnHandle`، `TurnEvent` (`TextDelta`، `ToolCall`، `PendingRequest(Approval)`)، `RuntimeConfig`، `ToolProvider`، `ApprovalPolicy { ASK, REMEMBER, APPROVE_ALL, DENY_ALL }`.
- MCP: `McpClient.http(...)` + `McpToolProvider(...)`؛ پروتکل `2026-07-28` و Legacy 2025.
- Session پایدار در `.flog` (بدون SQLite)؛ `FlogSessionStore(profileRoot)` و `prepareForBackground()`.
- اندروید: بدون `Context`؛ فقط مسیر پوشهٔ خصوصی اپ. minSdk 26، Kotlin 2.4.21، JDK 17، AGP 9.4.1.
- ریسک: `1.0.0-SNAPSHOT` است و منتشر نشده؛ APIهای App Server آزمایشی‌اند؛ Opt-inهای `ExperimentalAgentRuntimeApi` زیادند. راه‌حل: پورت `AgentRuntimePort` متعلق به اپ و پین commit.
- الگوی Provider: `OpenAiModelClient(apiKeyProvider, model, baseUrl, stream)`.

## DSHBox (GPL-3.0) — فقط مطالعه

- BrowserPort به شکل «پاکت JSON نسخه‌دار» با generation کنترل/نشست است، نه یک Interface ساده: هر تصاحب یا بستن، Generation را بالا می‌برد و درخواست کهنه fail-closed می‌شود.
- Capability اعلان + مشاهده می‌شود (`CapabilitiesObserved`)، نه فرض.
- عمر Task از عمر Page جداست (بودجه، deadline، `NEEDS_RECONCILIATION`).
- Approval یک‌بارمصرف با گره خوردن به هویت صفحه و چرخه عمر.
- امنیت: دسترسی فایل خاموش، mixed content هرگز، CDP فقط روی LocalSocket خصوصی، دانلود محدود، آپلود `.ssh`/کلیدها/`.env` رد.
- نتیجه: ایده‌ها را مستقل پیاده می‌کنیم (فاز Remote/Browser)؛ کد وارد نمی‌شود.

## Tarkh (AGPL-3.0) — فقط ایده

- سطح ابزار کوچک: شش ابزار (open/click/type/scroll/extract/done) + Snapshot شماره‌دار و فشرده از DOM.
- Parse مقاوم Tool Call: `tool_calls` بومی، سپس تگ‌ها، JSON fenced، اسکن متوازن؛ یک Retry سخت‌گیرانه برای خروجی خراب.
- محافظ حلقه: امضای کانونی فراخوانی؛ سه بار یکسان = توقف؛ بودجه گام؛ تأیید انسانی برای کلیک/تایپ.
- Guardrail URL: allowlist طرح، بلاک metadata و loopback (مگر با اجازه صریح).
- ضعف: JS خام با رشته‌سازی از مقادیر مدل، sleep ثابت، نبود Generation/Journal.

## Rakh (بدون LICENSE → همه حقوق محفوظ) — فقط مرجع طراحی

- Approval: تفکیک inline و غیر inline با پیش‌فرض امن، Promise پارک‌شده با کلید `${tabId}:${toolCallId}`، رد با دلیل قابل ارسال به مدل، `cancelAllApprovals` هنگام توقف.
- Command policy سه‌حالته + allow/deny با glob؛ deny اولویت دارد؛ واکشی wrapperها (`bash -c`) قبل از تطبیق.
- Diff قبل از اعمال با Baseline اصلی؛ lifecycle: mutation policy → todo → worktree lease → pre-validation → diff → approval → dispatch.
- MCP Registry با نام‌گذاری `mcp_<server>_<tool>` و پسوند در تداخل.
- ضعف: مرز Path فقط در لایه TypeScript بود، نه لایه Native.

## Xal (MIT) — الگو + امکان استفاده کتابخانه‌ای

- همه‌چیز Plugin: `PluginContext.registerTool/Provider/Hook/Prompt/PolicyRule/PermissionRules/Secrets/Ui/ToolRenderer`؛ ثبت تراکنشی (شکست = هیچ سهمی).
- Hook chain: `prompt`, `before_tool`, `after_tool`, `before_complete`, `turn_end`؛ ترتیبی، با deadline، abort-signal، fail-closed.
- Permission pipeline: deny → read-only → policy rules → config rules → پیش‌فرض allow؛ الگوی `tool(subject)`.
- ترتیب اجرا: اعتبارسنجی JSON Schema → Permission → Approval (once/session/always) → اجرا با AbortSignal.
- ایمنی: read-before-write coverage، نوشتن مرحله‌ای اتمیک، خروجی محدود با فایل بازیابی، Redaction قبل از ذخیره.
- ماژول‌های قابل استفاده MIT (با حفظ LICENSE): `tools/arguments.ts`، `tools/output.ts`، `permissions/rules.ts`، `hooks/registry.ts`، `plugins/load.ts`، crate `xal-native` (diff/redactor/session lock).

## PalmClaw (AGPL-3.0، دوگانه) — فقط مطالعه

- الگوهای خوب: Container به‌عنوان Composition Root؛ Gatewayهای باریک برای UI (`ChatRepository`، `RuntimeExecutionGateway`)؛ Registry با Owner-scoped replace/remove؛ Mutex به‌ازای Session + Semaphore سراسری؛ Workspace به‌ازای Session؛ خطاهای ساختاریافتهٔ ابزار با Hint؛ Foreground Service به‌عنوان پوسته با Runtime ref-counted.
- ضدالگوها: `ChatViewModel` ۲٬۶۴۹ خطی؛ Runtime یکپارچهٔ ۱٬۴۴۴ خطی؛ Singleton سراسری `AndroidUserActionBridge`؛ `ThreadLocal` برای Session؛ Tool Context قابل تغییر.

## ابزارهای عیب‌یابی عامل (logs و system)

ابزارهای خواندن لاگ و بررسی وضعیت سیستم که عامل در پروفایل مصرف‌کننده هم دارد:

- `logs.search` (کم‌خطر): جستجوی متن در جدول `app_log` با فیلتر اختیاری سطح (D/I/W/E)، تگ و تعداد (پیش‌فرض ۲۰، حداکثر ۱۰۰).
- `logs.recent` (کم‌خطر): آخرین سطرهای لاگ با فیلتر حداقل سطح.
- `logs.errors` (کم‌خطر): فقط سطرهای هشدار و خطا (W/E) برای عیب‌یابی سریع.
- `logs.clear` (متوسط‌خطر): پاک‌کردن همهٔ لاگ‌ها؛ چون تغییر می‌دهد، نیاز به تأیید کاربر دارد.
- `system.status` و `system.capabilities` و `system.modules` و `system.version` (کم‌خطر): وضعیت ابزارها و افزونه‌ها، قابلیت‌های فعال، مصرف حافظهٔ JVM و نسخهٔ اپ/دستگاه/موتور اجرا.
- `system.resource_usage` (کم‌خطر): حافظه و فضای ذخیره‌سازی دستگاه؛ بدون روت، CPU و رم هر فرآیند در اندروید خوانده نمی‌شود.

خروجی همه کوتاه است (تاریخ شمسی، سطح، تگ، پیام بریده‌شده) و لاگر پیش از ذخیره، کلیدها و توکن‌ها را حذف می‌کند.

## جمع‌بندی برای محصول ما

1. قراردادهای خودمان (`AgentRuntimePort`، `ToolManifest`، `ApprovalGate`) مستقل از کتابخانه‌ها.
2. مدل Generation/Ownership (از DSHBox) برای صفحه‌ها و Taskهای طولانی.
3. چرخهٔ Tool به ترتیب Xal + Approval گره‌خورده به هش آرگومان (از Rakh).
4. UI باریک روی Gateway (از PalmClaw) بدون God Object.
5. هیچ کد GPL/AGPL وارد اپ نمی‌شود.
