# Cliproid — Project Handoff Context

> **استخدام الملف ده:** افتح فولدر `cliproid` في شات جديد وحطله الملف ده عشان يكمل من نفس النقطة اللي وقفنا عندها بالظبط.

---

## 1. فكرة المشروع ومتطلبات المستخدم
تطبيق أندرويد **للاستخدام الشخصي فقط** (APK مباشر، مش لـ Google Play) باسم **Cliproid**:
- يحفظ **كل حاجة المستخدم ياخد منها نسخة (Clipboard History)** تلقائياً.
- **غير محدود** و**لوكال 100%** على الموبايل (SQLite محلي، بدون سيرفرات وبدون Google Backup).
- **مفيش أي خلاف مع أي كيبورد** (التطبيق مش كيبورد — المستخدم يفضل شغال بكيبورده العادي).
- **مراقبة الخلفية عبر Shizuku (بدون روت)** — Event-Driven بدون Polling عشان ميسحبش بطارية ولا معالج.
- **إمكانية إرسال/تصدير هيستوري الكليببورد كله مرة واحدة** (أو تصنيف معين فقط) بصيغ `TXT` / `CSV` / `JSON` + استيراد نسخة `JSON`.
- **تصنيف تلقائي محلي (بدون نت ولا AI):**
  - YouTube Shorts / YouTube Videos
  - Instagram Reels / Instagram Profiles / Instagram Posts
  - TikTok / Facebook / X (Twitter) / Telegram / WhatsApp
  - روابط عامة / أرقام تليفونات / إيميلات / نصوص عادية
- **تجاهل النصوص الحساسة (الباسوردات)** (`EXTRA_IS_SENSITIVE`) افتراضياً مع إمكانية التحكم فيها.

---

## 2. مواصفات جهاز المستخدم وبيئة العمل
- **الموبايل:** Samsung Galaxy A13 على آخر تحديث (Android 14 / One UI 6.x) — **الموبايل تقيل جداً**، لذلك التطبيق مبني **Native Kotlin + XML** بدون Flutter وبدون Jetpack Compose وبدون Room/KSP عشان يكون خفيف جداً في الرام والحجم وسريع في الفتح والتمرير.
- **طريقة البناء:** المستخدم **مش عايز يبني محلياً** على الماك (مفيش Java/Android SDK على الماك) — البناء بالكامل عبر **GitHub Actions**.
- **مسار المشروع المحلي:**
  `/Users/muhammednnawar/Desktop/Data/Programming Work/antigravity/.gemini/antigravity/scratch/cliproid`
- **الريبو على GitHub:**
  `https://github.com/muhammednnnawar-ops/cliproid.git` (branch: `main`)

---

## 3. اللي تم بناؤه بالفعل (Commit `d300b74` — 43 ملف)
المشروع بالكامل مكتوب وجاهز ومتسجل في Commit محلي على `main`:

### إعدادات البناء و GitHub Actions
- `settings.gradle.kts`, `build.gradle.kts`, `gradle.properties`, `app/build.gradle.kts`
  - Gradle `8.7`، AGP `8.5.2`، Kotlin `2.0.20`، JDK `17`
  - `minSdk = 29`, `compileSdk = 34`, `targetSdk = 34`
  - `buildFeatures { aidl = true; viewBinding = true }`
  - `isMinifyEnabled = true`, `isShrinkResources = true` للـ Release APK (حجم صغير جداً)
- `app/cliproid-personal.p12`: مفتاح توقيع PKCS12 شخصي ثابت (`alias: cliproid`, `pass: cliproid123`) عشان كل التحديثات المستقبلية من GitHub Actions تتثبت فوق النسخة القديمة بدون مسح قاعدة بيانات الكليببورد.
- `app/proguard-rules.pro`: قواعد Keep لـ Shizuku و HiddenApiBypass و `IClipboard` / `IOnPrimaryClipChangedListener`.
- `.github/workflows/build.yml`:
  - يشتغل تلقائياً مع كل `push` على `main` أو يدوياً عبر `workflow_dispatch`.
  - يبني `gradle assembleRelease --no-daemon`، يعيد تسميته لـ `Cliproid.apk`، يرفعه كـ Artifact، وينشره مباشرة على GitHub Release باسم `latest` عشان يتحمل بضغطة واحدة من متصفح الموبايل.

### الكود الأساسي (`com.cliproid.app`)
- `CliproidApp.kt`: يفعّل `HiddenApiBypass.addHiddenApiExemptions("L")` على Android 9+ وينشئ قناة الإشعارات الصامتة (`IMPORTANCE_MIN`).
- `app/src/main/aidl/android/content/IOnPrimaryClipChangedListener.aidl`: واجهة AIDL المطلوبة للاستماع الفوري لتغييرات الكليببورد.
- `shizuku/ShizukuClipboardBridge.kt`: يتصل بـ `IClipboard` عبر `ShizukuBinderWrapper(SystemServiceHelper.getSystemService("clipboard"))` بـ Dynamic Reflection تتوافق تلقائياً مع توقيعات Android 10–15 / One UI 6 (`com.android.shell`, `userId=0`, `deviceId=0`).
- `service/ClipboardMonitorService.kt`: Foreground Service خفيفة (`foregroundServiceType="specialUse"` لـ Android 14)، تتصل بـ Shizuku تلقائياً وتعيد الاتصال عند تشغيله، وتمنع التكرار الذاتي عند النسخ من داخل التطبيق (`markSelfCopied`).
- `service/BootReceiver.kt`: يعيد تشغيل الخدمة بعد إعادة تشغيل الموبايل.
- `data/ClipCategory.kt` & `data/ClipClassifier.kt`: مصنّف محلي سريع للروابط والأرقام والإيميلات والنصوص.
- `data/ClipDatabase.kt`: SQLiteOpenHelper بوضع WAL وفهارس للفرز والتصنيف و SHA-256 لمنع التكرار، مع تحميل بالصفحات (50 عنصر/صفحة) و streaming export بـ O(1) RAM.
- `export/ClipExporter.kt`: تصدير لـ `TXT`، `CSV` (مع UTF-8 BOM لدعم العربي في Excel)، و `JSON` + دالة `parseJsonBackup` للاستيراد.
- `ui/MainActivity.kt` & `ui/ClipAdapter.kt`: واجهة داكنة خفيفة، بانر حالة Shizuku تفاعلي، بحث فوري، شرائح تصنيف بالعدد، نسخ بضغطة، عرض كامل بالضغط المطول، فتح الروابط، تثبيت (Pin)، تصدير ومشاركة، استيراد JSON، واختصار إعدادات بطارية سامسونج (Unrestricted).

### المكتبات المستخدمة
- `dev.rikka.shizuku:api:13.1.5` & `dev.rikka.shizuku:provider:13.1.5`
- `org.lsposed.hiddenapibypass:hiddenapibypass:6.2`
- `androidx.core:core-ktx:1.13.1`, `appcompat:1.7.0`, `material:1.12.0`, `recyclerview:1.3.2`, `constraintlayout:2.1.4`, `lifecycle-runtime-ktx:2.8.6`, `kotlinx-coroutines-android:1.8.1`

---

## 4. الوضع الحالي والخطوات الجاية بالترتيب
1. **الوضع الحالي:** كل الكود معمول له `git commit` محلياً (`d300b74`) لكن **لسه ما اترفعش لـ GitHub** بسبب إن `git push` طلب توكن GitHub.
   - تم تثبيت إضافة **GitHub plugin** في Antigravity بحساب `muhammednnnawar-ops` (لو لسه `gh auth status` مش شايف التوكن، تحديث/إعادة تشغيل Antigravity هيصلحه).
2. **الخطوة الجاية 1 — الرفع لـ GitHub:**
   من جوا فولدر `cliproid`:
   ```bash
   git push -u origin main
   ```
   (باستخدام `Username: muhammednnnawar-ops` و `Password: Personal Access Token` بصلاحيات `repo` و `workflow`).
3. **الخطوة الجاية 2 — متابعة GitHub Actions:**
   - مراقبة Workflow: `Build Cliproid APK` في تبويب Actions.
   - لو حصل أي خطأ في البناء (Gradle / Kotlin / ProGuard / Release)، إصلاحه وعمل push تاني.
4. **الخطوة الجاية 3 — التجربة على Samsung Galaxy A13:**
   - تحميل `Cliproid.apk` من: `https://github.com/muhammednnnawar-ops/cliproid/releases/latest`
   - تشغيل **Shizuku** عبر Wireless Debugging، فتح Cliproid والسماح بصلاحية Shizuku، وضبط البطارية على **Unrestricted / غير مقيد**.
   - اختبار: النسخ في الخلفية، التصنيف التلقائي (YouTube Shorts / IG Reels / IG Profiles)، والتصدير والمشاركة.
