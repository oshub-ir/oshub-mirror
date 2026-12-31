# OSHub Mirror Pro 📺🚗

آینهٔ صفحهٔ گوشی روی مانیتور ماشین (Android Auto) با **کنترل لمسی بدون روت**، **قفل خودکار چرخش افقی**، **کامپوزیتور واقعی FIT / FILL / STRETCH**، **خاموش/کم‌نور کردن صفحهٔ گوشی حین میرور**، **دکمهٔ نوتیف و پنل بالا (Quick Settings)**، **قفل عضویت کانال @oshub_ir**، **صدای ماشین/بلوتوث با کنترل کامل پخش**، **ژست‌های کامل (Tap / Double-Tap / Long-Press / Pinch / Scroll / Fling)** و **داشبورد زنده**.

<img alt="Android Auto" src="https://img.shields.io/badge/Android-Auto-22D3EE" /> <img alt="versionName" src="https://img.shields.io/badge/version-2.2--Pro-8B5CF6" /> <img alt="minSdk" src="https://img.shields.io/badge/minSdk-26-8B5CF6" /> <img alt="targetSdk" src="https://img.shields.io/badge/targetSdk-34-22C55E" />

> نسخهٔ **2.2-Pro** (`versionCode = 4`، `versionName = "2.2-Pro"`) چهار ستون اصلی را اضافه می‌کند: کامپوزیتور واقعی `ImageReader → Canvas` با سه حالت FIT / FILL / STRETCH و رعایت ناحیهٔ دید میزبان (نوار کناری Coolwalk و ساعت دیگر روی نوار وضعیت گوشی نمی‌افتد؛ گوشی ۲۰:۹ در حالت پیش‌فرض STRETCH کل مانیتور را بدون حاشیه و بدون برش پر می‌کند)، دو سطح خاموش/کم‌نور کردن صفحهٔ گوشی با بازگردانی تضمین‌شده، دکمه‌های نوتیف و پنل بالا روی مانیتور و نوتیفیکیشن، و قفل عضویت کانال `@oshub_ir` (همان قرارداد `@OshubDLBot` و Fail-Open برای اعضای تأییدشده) با کارت QR فارسی روی مانیتور. همهٔ قابلیت‌های 2.1-Pro (KingInstaller، راهنماهای برند/اندروید، صدا، داشبورد) دست‌نخورده مانده‌اند.

## 🚀 نسخهٔ 2.2-Pro — چهار ستون اصلی

- **۱) نمایش تمام‌صفحهٔ واقعی روی همهٔ گوشی‌ها (حتی شیائومی/HyperOS بدون `wm size`):** `MirrorCompositor` (فایل `MirrorCompositor.kt`) صفحهٔ گوشی را با `VirtualDisplay + ImageReader` (`RGBA_8888`، `maxImages = 3`، `HandlerThread` اختصاصی) در ابعاد واقعی جهت فعلی گوشی (فقط در صورت عبور از سقف کیفیت کوچک می‌شود، ابعاد همیشه زوج) می‌گیرد و با `lockHardwareCanvas()` (با fallback به `lockCanvas(null)`) و `Paint.FILTER_BITMAP_FLAG` روی سطح ماشین می‌کشد. `rowStride`/`pixelStride` (Qualcomm/MTK/شیائومی/Exynos) امن مدیریت می‌شود، هر `Image` در `finally` بسته می‌شود، چرخش گوشی/تغییر کیفیت `VirtualDisplay` را resize و `ImageReader` را تمیز بازسازی می‌کند.
  - **سه حالت نمایش:** `STRETCH` (پیش‌فرض — کشش کامل: کل صفحه، بدون برش و بدون حاشیه)، `FILL` (پرکردن با برش حاشیهٔ کناری)، `FIT` (نسبت اصلی با حاشیهٔ مشکی). دکمهٔ کلاستر کنار تصویر در هر لمس FIT → FILL → STRETCH را زنده عوض می‌کند.
  - **ناحیهٔ دید میزبان:** `onVisibleAreaChanged`/`onStableAreaChanged` به سرویس و کامپوزیتور می‌رسد؛ با تنظیم «احترام به نوار کناری Android Auto» (پیش‌فرض روشن) فقط داخل ناحیهٔ دید رسم می‌شود و بیرون آن مشکی می‌ماند.
  - **نگاشت لمس تک‌منبعی:** لمس/ژست‌ها در هر سه حالت و با/بدون inset از همان `MirrorMath.computeDestination` (`Destination` شامل `visible/content/target` و `scaleX/scaleY`) و با تبدیل پیکسل کپچر به پیکسل واقعی نمایشگر محاسبه می‌شوند.
  - **هم‌ترازی اختیاری Shizuku:** کلید «تطبیق واقعی رزولوشن (Shizuku wm size)» پیش‌فرض خاموش است؛ اگر روشن و دسترسی داده شود، نسبت نمایش گوشی را با ناحیهٔ دید هم‌تراز می‌کند و با توقف/جدا شدن/کرش تضمین‌شده `wm size reset` می‌کند.
- **۲) خاموش/کم‌نور کردن صفحهٔ گوشی حین میرور (بدون سیاه شدن مانیتور):** هرگز overlay سیاه روی صفحه نمی‌رود (وگرنه MediaProjection هم سیاه ضبط می‌کند!). **Tier 1 — کم‌نور کامل:** روی همان پنجرهٔ ۱×۱ `TYPE_APPLICATION_OVERLAY` مقدار `screenBrightness = 0.01f` اعمال می‌شود (۱۰۰٪ گوشی‌ها، اندروید ۸–۱۷، بدون Shizuku/Root) + گزینهٔ اختیاری «کاهش نور سیستم با Shizuku» (`settings put system screen_brightness 0`) با ذخیرهٔ مقدار اصلی و بازگردانی. **Tier 2 — خاموش‌کردن واقعی پنل (آزمایشی، Shizuku/Root):** کلید جداگانه و پیش‌فرض خاموش؛ با `app_process` و کلاس `PanelPowerCli` متد `SurfaceControl.setDisplayPowerMode(token, 0)` (اندروید ۱۰–۱۳: `getInternalDisplayToken`/`getPhysicalDisplayIds`؛ اندروید ۱۴+: `com.android.server.display.DisplayControl`) و همیشه بازگردانی `POWER_MODE_NORMAL (2)` روی توقف/جدا شدن/خاموش‌کردن/نابودی سرویس/کرش-گارد. اگر ROM اجازه ندهد، صادقانه پیام می‌دهد و خودکار به Tier 1 برمی‌گردد (نکته: در برخی اندروید ۱۴–۱۶ خاموش‌کردن پنل می‌تواند فریم‌ها را فریز کند — Google Issue 303565669). دکمهٔ ۱-لمسی «صفحه» در کلاستر کنار تصویر، اکشن «کم‌نور» در نوتیفیکیشن و کلیدهای صفحه در داشبورد؛ با جدا شدن یا توقف میرور، نور/پنل همیشه خودکار برمی‌گردد.
- **۳) دکمه‌های نوتیف و پنل بالا (بدون کشیدن انگشت روی مانیتور!):** در `TouchAccessibilityService` دو متد `openNotifications()` و `openQuickSettings()` با `GLOBAL_ACTION_NOTIFICATIONS` / `GLOBAL_ACTION_QUICK_SETTINGS`. `ActionStrip` بالای صفحه (۴ دکمهٔ عنوان‌دار): **نوتیف**، **پنل بالا**، **بازگشت**، **خانه**. `MapActionStrip` کنار تصویر (۴ دکمهٔ فقط-آیکون): **مقیاس (FIT/FILL/STRETCH)**، **چرخش**، **صفحه (کم‌نور)**، **موزیک**. نوتیفیکیشن هم ۵ اکشن دارد: توقف / نوتیف / پنل / مقیاس / کم‌نور. اگر Accessibility فعال نباشد، `CarToast` یادآوری می‌کند.
- **۴) قفل عضویت کانال `@oshub_ir` (همان معماری OSHub Player v2.6):** `ChannelGateManager` با `SharedPreferences` به نام `oshub_mirror_gate` و ارسال `device = "OSHub Mirror · <MANUFACTURER> <MODEL>"` به `https://oshub-locker-bot.vercel.app` (`POST /api/app-verify` و `/api/app-check`). اعضای فعال بی‌صدا و بدون پاپ‌آپ باز می‌شوند؛ چک بی‌صدا با فاصلهٔ ۱۵ ثانیه؛ قطعی نت/تایم‌اوت/503/پاسخ بدون فیلد `member` کاملاً **Fail-Open** است. خروج از کانال (`left_channel`) فوراً قفل می‌کند (توکن می‌ماند)، میرور را متوقف و نور/اندازهٔ نمایش را برمی‌گرداند؛ `401 invalid_token` توکن را پاک می‌کند. صفحهٔ قفل گوشی (`ChannelGateOverlayView`) با RTL تیره-نئون: «دریافت کد از @OshubDLBot»، ورودی کد ۶ رقمی با ارقام فارسی/عربی، «ورود و فعال‌سازی»، و در حالت left_channel «عضویت دوباره در @oshub_ir»، «بررسی دوباره عضویت» و «تعویض اکانت تلگرام» + ردیف وضعیت «عضویت کانال OSHub» در تنظیمات. روی مانیتور، کامپوزیتور به‌جای فریم گوشی کارت فارسی تیره-نئون با **QR واقعی ZXing** (`com.google.zxing:core:3.5.3`) رسم می‌کند و `ActionStrip` فقط دکمهٔ «بررسی مجدد» دارد (بدون `MapActionStrip` و بدون تزریق لمس).

- **ریشهٔ واقعی:** Android Auto 17.7 / 17.9 / 18.1 اعتبارسنجی می‌کند: اگر `initiatingPackageName == com.google.android.packageinstaller` باشد، `installerPackageName` را می‌خواند؛ وگرنه خود `initiatingPackageName` را. `com.android.shell` همیشه رد می‌شود و گزینهٔ «Unknown sources» شامل اپ‌های `TEMPLATE`/`PROJECTION` نمی‌شود. نسخهٔ 2.0 با `pm install -i com.android.vending` نصب می‌کرد که `initiatingPackageName = com.android.shell` می‌گذاشت و همیشه رد می‌شد.
- **ترفند Shizuku (KingInstaller):** اول `IActivityTaskManager.startActivityAsUser(intent, callingPackage="com.android.shell", …)` از طریق `ShizukuBinderWrapper`، و در صورت شکست همان دستور دقیق KingInstaller با `am start -n <installer> -a android.intent.action.INSTALL_PACKAGE --grant-read-uri-permission -d <content-uri> -t application/vnd.android.package-archive --es android.intent.extra.INSTALLER_PACKAGE_NAME 'com.android.vending' --ez android.intent.extra.NOT_UNKNOWN_SOURCE true --es android.intent.extra.REFERRER_NAME 'android-app://com.android.vending' --ei android.content.pm.extra.INSTALL_REASON 1` از طریق shell شیزوکو.
- **نصب کلاسیک:** نصب‌کنندهٔ سیستمی را با `ComponentName` صریح (از `queryIntentActivities`، بدون پنجرهٔ انتخاب) باز می‌کند و همین دو Extra را می‌فرستد (تأییدشده روی One UI ۱۶/۱۷ و Pixel اندروید ۱۶).
- **ترفند Root (اختیاری):** همان دستور `am start` با `su 2000 -c` — هیچ‌وقت نصب خاموش `pm install`.
- **دکمهٔ «رفرش دسترسی‌ها + Android Auto»:** بعد از تأیید پنجرهٔ نصب، `am force-stop` روی Android Auto و باز کردن تنظیمات برای Customize launcher.
- **تشخیص زندهٔ منبع نصب:** هر دو فیلد `Installed by` (`installerPackageName`) و `Requested by` (`initiatingPackageName`) روی صفحه، و پیل قرمز وقتی `initiatingPackageName == com.android.shell` باشد؛ پیل سبز فقط وقتی قانون واقعی AA پاس شود.
- **راهنمای همهٔ برندها و همهٔ نسخه‌های اندروید:** کارت «راهنما و تنظیمات مخصوص برند گوشی» (سامسونگ، شیائومی/پوکو/ردمی، وان‌پلاس/اوپو/ریلمی، پیکسل/ناتینگ/موتورولا/آنر/رد‌مجیک، هواوی/بدون GMS) و کارت «راهنما و تنظیمات مخصوص نسخهٔ اندروید» (اندروید ۸–۹ تا ۱۷) با نشان «⭐ گوشی شما / ⭐ نسخهٔ گوشی شما» و میان‌برهای یک‌لمسی تنظیمات توسعه‌دهنده، نصب اپ ناشناس، اطلاعات برنامه (Restricted Settings)، باتری و Android Auto.
- **محدودیت‌های صادقانه:** سامسونگ (Knox/SecPackageInstaller ترفند Shizuku را فیلتر می‌کند؛ کلاسیک اول)، شیائومی (Install via USB و USB debugging (Security settings) در Developer Options)، HyperOS 4 / اندروید ۱۷ (گاهی فقط Root یا XLauncher)، اندروید ۱۳ با پچ مارس ۲۰۲۳ (CVE-2023-21017)، و گوشی‌های بدون Google Play Services/Android Auto رسمی. تست روی گوشی واقعی همچنان لازم است.

---

## ✨ چه کار می‌کند؟

| قابلیت | توضیح |
| --- | --- |
| 🖥️ **Mirror (MediaProjection)** | تصویر زندهٔ صفحهٔ گوشی را با سرویس Foreground از نوع `mediaProjection` روی `Surface` مانیتور اندروید اتو نشان می‌دهد. |
| 👆 **کنترل لمسی (AccessibilityService)** | لمس، اسکرول و فلیک روی مانیتور را با `dispatchGesture` روی گوشی اجرا می‌کند (بدون روت). |
| 🔄 **قفل چرخش افقی (Overlay Rotation Lock)** | با یک پنجرهٔ نامرئی ۱×۱ روی صفحه (`SYSTEM_ALERT_WINDOW`) گوشی را افقی نگه می‌دارد تا تصویر تمام‌صفحه روی مانیتور بیفتد؛ دکمهٔ «چرخش» روی مانیتور آن را روشن/خاموش می‌کند. |
| 📐 **Letterbox / Pillarbox Mapping** | اختلاف نسبت تصویر گوشی (مثلاً ۲۰:۹) و مانیتور (مثلاً ۱۶:۹) را دقیق محاسبه می‌کند: روی اندروید ۱۴+ از ابعاد دقیق `onCapturedContentResize` و در بقیهٔ نسخه‌ها از `maximumWindowMetrics` استفاده می‌شود؛ لمس‌های روی نوار مشکی نادیده گرفته می‌شوند و مختصات لمس دقیقاً روی همان پیکسل گوشی می‌افتد. |
| 🔘 **دکمه‌های مانیتور** | «چرخش» (تغییر حالت افقی/عمودی، با ✓ وقتی فعال است)، «بازگشت» و «خانه» روی مانیتور. |
| 🛑 **توقف سریع** | دکمهٔ «توقف اشتراک‌گذاری صفحه» در اپ + اکشن «توقف» روی نوتیفیکیشن. |
| 🛠️ **نصب خودکار با Shizuku (دکمهٔ ۰)** | بدون روت: دستورهای دسترسی را اجرا می‌کند (`ACCESS_RESTRICTED_SETTINGS`، `SYSTEM_ALERT_WINDOW`، `POST_NOTIFICATIONS`، معافیت Doze، force-stop اندروید اتو) و سپس خودِ اپ را با منبع گوگل‌پلی (`com.android.vending`) نصب مجدد می‌کند تا در Android Auto دیده شود. |
| 📦 **نصب کلاسیک با پرچم Play Store** | بدون Shizuku: APK فعلی را در `cache/apk` کپی و با `FileProvider`، `EXTRA_INSTALLER_PACKAGE_NAME=com.android.vending` و `EXTRA_NOT_UNKNOWN_SOURCE` به نصب‌کنندهٔ سیستم می‌دهد (پیشنهادی سامسونگ One UI / اندروید ۱۵–۱۶). |
| 🔎 **تشخیص دقیق منبع نصب** | هر دو فیلد `installingPackageName` و `initiatingPackageName` را نشان می‌دهد؛ پیل «Play Store» سبز وقتی آمادهٔ Android Auto است. |
| 🧭 **راهنمای هوشمند برند (OEM)** | بنر نکتهٔ مخصوص سامسونگ / شیائومی / وان‌پلاس-اوپو-ریلمی / سایر برندها + دکمهٔ باز کردن تنظیمات Android Auto. |
| 🔊 **صدای ماشین / بلوتوث (Pro)** | کارت زندهٔ مسیر صوتی: تشخیص بلوتوث A2DP/SCO، USB (Android Auto / هدست)، سیمی، AUX و بلندگوی گوشی؛ کلیدهای مدیای گوشی (**پخش/توقف، بعدی، قبلی**)، **سکوت/لغو سکوت**، **ولوم − / + / حداکثر** با نمایش درصد و نوار ولوم، و میان‌بر **تنظیمات بلوتوث**. OSHub Mirror **هیچ‌وقت Audio Focus نمی‌گیرد** تا موزیک شما قطع نشود. |
| 🖼️ **Fit / Fill (Pro)** | `FIT` = تصویر کامل با حاشیهٔ مشکی (پیش‌فرض)؛ `FILL` = لبه‌به‌لبه و بدون حاشیه (center-crop) با هم‌ترازی موقت نسبت‌تصویر گوشی با مانیتور از طریق Shizuku (`wm size`، با بازگردانی خودکار روی توقف/جدا شدن/کرش). اگر Shizuku در دسترس نباشد، FILL صادقانه به FIT برمی‌گردد. |
| 🎚️ **پروفایل کیفیت / FPS (Pro)** | `Eco` (حداکثر 720p)، `Balanced` (حداکثر 1080p — پیش‌فرض)، `Ultra` (رزولوشن بومی سطحِ ماشین). رزولوشن `VirtualDisplay` بلافاصله با تغییر پروفایل resize می‌شود. |
| 👆 **ژست‌های کامل (Pro)** | لمس، **Double-Tap** (دو لمس سریع ≤۲۸۰ms و ≤۴۰px)، **Long-Press** (نگه‌داشتن ۵۵۰ms؛ چون `SurfaceCallback` رویداد down/up نمی‌دهد، با سه لمس سریع پشت‌سرهم روی یک نقطه فعال می‌شود)، **Pinch/Spread دو‌انگشتی** (`onScale` → ژست دو‌مسیرهٔ هم‌زمان با throttle)، اسکرول نرم و فلیک؛ حساسیت `نرمال` / `سریع`. |
| 📊 **داشبورد زنده (Pro)** | رزولوشن میرور (VirtualDisplay)، حالت نمایش، کیفیت، اندازهٔ سطح ماشین، نرخ نمایشگر منبع (Hz)، مدت میرور (ساعت:دقیقه:ثانیه)، و خلاصهٔ صدا/ولوم — همه به‌صورت زنده. |
| 🚀 **اجرای سریع برنامه‌ها (Pro)** | نوار برنامه‌های نصب‌شده (یوتیوب، یوتیوب موزیک، نشان، بلد، ویز، تلگرام، اسپاتیفای، آپارات) برای باز کردن با یک لمس قبل از رانندگی (از طریق `<queries>` امن). |
| 🔔 **کنترل از نوار اعلان (Pro)** | چهار اکشن روی نوتیفیکیشن: **توقف**، **چرخش**، **Fit/Fill** و **موزیک (Play/Pause)** + متن وضعیت (رزولوشن و حالت). |
| 💡 **نگه‌داشتن صفحه روشن / کاهش نور (Pro)** | `PARTIAL_WAKE_LOCK` با مهلت ایمنی ۶ ساعته + `FLAG_KEEP_SCREEN_ON` روی پنجرهٔ ۱×۱ (بدون پوشاندن صفحه)، و کاهش نور صفحهٔ گوشی حین میرور (`screenBrightness`) با بازگردانی تمیز در `onPause`/`onDestroy`. |

---

## 📁 ساختار پروژه

```
oshub-mirror/
├── .github/workflows/build.yml        # بیلد خودکار APK با GitHub Actions
├── settings.gradle.kts
├── build.gradle.kts
├── gradle.properties
├── README.md
└── app/
    ├── build.gradle.kts
    └── src/main/
        ├── AndroidManifest.xml
        ├── res/
        │   ├── values/
        │   │   ├── strings.xml          # app_name + accessibility_description
        │   │   └── themes.xml           # Theme.OSHubMirror (دارک #080B14)
        │   ├── drawable/
        │   │   ├── ic_launcher.xml      # آیکون اپ (گرادیان سایان → بنفش)
        │   │   ├── ic_rotate.xml        # آیکون دکمهٔ چرخش (CarIcon)
        │   │   ├── ic_back.xml          # آیکون دکمهٔ بازگشت (CarIcon)
        │   │   ├── ic_home.xml          # آیکون دکمهٔ خانه (CarIcon)
        │   │   ├── ic_notification.xml  # آیکون نوتیفیکیشن
        │   │   └── ic_stop.xml          # آیکون اکشن توقف
        │   └── xml/
        │       ├── automotive_app_desc.xml
        │       ├── accessibility_service_config.xml
        │       └── file_paths.xml          # FileProvider → cache/apk/ (نصب کلاسیک)
        └── java/com/oshub/mirror/
            ├── MainActivity.kt          # داشبورد Pro: پیل‌های وضعیت، داشبورد زنده، کارت صدای ماشین، تنظیمات Fit/Fill و کیفیت، اجرای سریع، راهنما
            ├── MirrorPreferences.kt     # تنظیمات مشترک (FIT/FILL، کیفیت، حساسیت ژست، Keep-Awake، چرخش خودکار، کاهش نور، پرچم ایمنی FILL) + Listener
            ├── MirrorMath.kt            # منبع واحد ریاضی FIT/FILL (Viewport، نگاشت لمس، تبدیل فاصله) + ScaleMode
            ├── CarMediaController.kt    # کلیدهای مدیا (Play/Pause/Next/Prev)، ولوم/سکوت، تشخیص مسیر صوتی و میان‌بر بلوتوث
            ├── ShellQuote.kt            # escape امن POSIX برای دستورهای شل Shizuku (قابل تست روی JVM)
            ├── ScreenCaptureConfigCompat.kt # جداسازی API 34 (MediaProjectionConfig.createConfigForDefaultDisplay)
            ├── ShizukuInstaller.kt      # تشخیص منبع نصب، دستورهای Shizuku، نصب مجدد با گوگل‌پلی، نصب کلاسیک FileProvider، wm size برای FILL
            ├── MirrorForegroundService.kt  # MediaProjection + VirtualDisplay (پروفایل کیفیت) + Overlay چرخش/Keep-Awake + FILL + اکشن‌های نوتیفیکیشن
            ├── TouchAccessibilityService.kt # نگاشت دقیق FIT/FILL، Tap/Double-Tap/Long-Press/Pinch/Scroll/Fling
            └── MirrorCarAppService.kt   # CarAppService دستهٔ Navigation + NavigationTemplate + ActionStrip (۴) + MapActionStrip (۴ آیکونی) + onScale
```

---

## 🚀 ارتقاهای Pro v2.0 (جزئیات فنی)

### ۱) صدا و کنترل مدیای ماشین (`CarMediaController.kt`)
- **قانون صادقانهٔ Android Auto:** صدای برنامه‌های گوشی (موزیک، ویدیو، یوتیوب، مسیریاب، تلگرام و…) از قبل توسط خود اندروید روی بلوتوث (A2DP) یا کانال صدای Android Auto به بلندگوهای ماشین می‌رود؛ Android Auto اجازهٔ تزریق PCM خام به سطح `NAVIGATION` را نمی‌دهد. پس OSHub Mirror **هرگز `requestAudioFocus` نمی‌کند و هیچ‌وقت موزیک شما را متوقف نمی‌کند**.
- کلیدهای مدیا با `AudioManager.dispatchMediaKeyEvent`: `KEYCODE_MEDIA_PLAY_PAUSE`، `KEYCODE_MEDIA_NEXT`، `KEYCODE_MEDIA_PREVIOUS` — هم از روی مانیتور ماشین و هم از روی گوشی.
- ولوم: `adjustStreamVolume` روی `STREAM_MUSIC` (+/−)، `setStreamVolume` تا حداکثر، و `ADJUST_MUTE` / `ADJUST_UNMUTE`؛ نمایش درصد و نوار ولوم.
- تشخیص زندهٔ مسیر صوتی با `AudioManager.getDevices(GET_DEVICES_OUTPUTS)`: بلوتوث A2DP/SCO/BLE، USB Headset/USB Device/USB Accessory، هدست/هدفون سیمی، AUX/Line، HDMI و بلندگوی گوشی؛ در صورت نبود خروجی خارجی، دکمهٔ **اتصال بلوتوث خودرو** (`Settings.ACTION_BLUETOOTH_SETTINGS`) نشان داده می‌شود.
- همهٔ فراخوانی‌های `AudioManager` داخل `try/catch (Throwable)` هستند تا در نبود دستگاه یا `SecurityException` هرگز کرش نکنند. ثابت‌های `AudioDeviceInfo.TYPE_*` در بایت‌کد inline شده‌اند (بدون خطر `NoSuchFieldError` روی اندروید ۸–۱۰).

### ۲) صفحهٔ ماشین (`MirrorCarAppService.kt`)
- `NavigationTemplate` با `NavigationInfo` آزاد (همان رفتار قبل) و دو نوار اکشن:
  - **ActionStrip اصلی** (محدودیت‌های واقعی `ACTIONS_CONSTRAINTS_NAVIGATION` در `androidx.car.app:app:1.4.0`: `maxActions=4`، `maxCustomTitles=4`، `maxPrimaryActions=1`، `TEXT_AND_ICON`) — چهار اکشن «**چرخش / چرخش ✓**»، «**موزیک**» (Play/Pause)، «**بازگشت**» و «**خانه**» هر کدام با آیکون برداری + عنوان کوتاه فارسی.
  - **MapActionStrip** (محدودیت‌های واقعی `ACTIONS_CONSTRAINTS_MAP`: `maxActions=4`، `maxCustomTitles=0` یعنی فقط آیکون بدون عنوان، `maxPrimaryActions=1`، `restrictBackgroundColorToPrimaryAction=true`) — چهار دکمهٔ آیکونی: **Fit/Fill** (`ic_fit`/`ic_fill`)، **قبلی** (`ic_prev`)، **بعدی** (`ic_next`) و **سکوت/صدا** (`ic_mute`/`ic_volume`). هیچ‌کدام عنوان ندارند تا در ران‌تایم هاست واقعی `IllegalArgumentException` ندهند.
- آیکون‌ها با `CarIcon.Builder(IconCompat.createWithResource(...)).setTint(CarColor.DEFAULT)` ساخته می‌شوند (نوع `TYPE_RESOURCE` در `CarIconConstraints.DEFAULT` مجاز است).
- `invalidate()` پس از هر تغییر وضعیت (چرخش، Fit/Fill، سکوت) و همچنین با تغییر تنظیمات از گوشی/نوار اعلان (از طریق `MirrorPreferences` listener در `ON_START`/`ON_STOP`/`ON_DESTROY`) صدا زده می‌شود.
- `onScale(focusX, focusY, scaleFactor)` به `TouchAccessibilityService.performScaleOnCar` وصل شده است.

### ۳) ژست‌ها و نگاشت لمس (`TouchAccessibilityService.kt` + `MirrorMath.kt`)
- `MirrorMath` تنها منبع ریاضیات است: `computeViewport`، `mapCarToPhone`، `effectiveMode`، `aspectMatches`، `carDistanceToPhone` — هم `TouchAccessibilityService` و هم `MirrorForegroundService` از همان استفاده می‌کنند (صفر درفت).
- **FIT:** `scale = min(carW/phoneW, carH/phoneH)`، وسط‌چین با حاشیهٔ مشکی؛ لمس روی نوار مشکی `null` می‌شود. **FILL:** `scale = max(...)` (center-crop) و کل سطح زنده است؛ اما فقط وقتی `fillDisplayActive` باشد و نسبت تصویر محتوا واقعاً با سطح ماشین بخواند (`effectiveMode`)، وگرنه به‌صورت خودکار FIT می‌شود تا لمس هرگز از تصویر جدا نشود.
- **Double-Tap:** دو `onClick` در بازهٔ ۲۸۰ms و فاصلهٔ ≤۴۰px → لمس دوم با مدت کوتاه (۳۲ms) فوراً ارسال می‌شود تا گوشی دابل‌تاپ را ثبت کند. **Long-Press:** ژست نگه‌داشتن ۵۵۰ms؛ چون Car App Library 1.4.0 رویداد down/up نمی‌دهد، با **سه لمس سریع پشت‌سرهم روی یک نقطه** فعال می‌شود (مستند در راهنمای اپ). **Pinch:** تجمع `scaleFactor` با آستانهٔ ۵٪، دو `StrokeDescription` هم‌زمان (انگشت چپ/راست) حول نقطهٔ فوکوس با clamp داخل صفحه، مدت ۱۱۰–۲۶۰ms و throttle بر اساس «ژست در حال اجرا» (هنگام تداخل با اسکرول صبر می‌کند).
- اسکرول/فلیک همان الگوریتم تثبیت‌شدهٔ v1 است؛ `NORMAL`/`FAST` آستانهٔ لغزش، مدت و طول فلیک را تنظیم می‌کند. همهٔ `dispatchGesture` و `performGlobalAction` داخل `try/catch` هستند.

### ۴) سرویس میرور (`MirrorForegroundService.kt`)
- **یک `VirtualDisplay` برای هر توکن MediaProjection:** ساخت فقط در `createOrUpdateVirtualDisplay` وقتی `virtualDisplay == null`؛ در ادامه فقط `resize()` + `setSurface()`.callback `MediaProjection` **قبل از** `createVirtualDisplay` ثبت می‌شود.
- `ServiceCompat.startForeground(this, 101, notification, FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)` (روی API 29+ نوع صریح، روی پایین‌تر بدون نوع) و همیشه `START_NOT_STICKY`.
- **پروفایل کیفیت:** `VirtualDisplay` با قید `maxLongSide` (`ECO=1280`, `BALANCED=1920`, `ULTRA=0 بومی`) و DPI متناسب ساخته/resize می‌شود؛ تغییر پروفایل حین میرور بلافاصله اعمال می‌شود.
- **FILL:** اگر نسبت تصویر گوشی با سطح ماشین یکی نبود و Shizuku در دسترس بود، روی یک Executor تک‌رشته‌ای `wm size` را برای هم‌ترازی نسبت اجرا و با خواندن خروجی `wm size` تأیید می‌کند (کوتاه‌ترین ضلع دست‌نخورده می‌ماند تا چگالی و اندازهٔ UI حفظ شود). با توقف/جدا شدن سطح/تغییر به FIT، `wm size reset` اجرا می‌شود؛ برای ایمنی در برابر کرش، پرچم `fill_override_active` در SharedPreferences ذخیره و در `MainActivity.onCreate` / `onCreate` سرویس پاک‌سازی می‌شود. درخواست‌های عقب‌افتاده با `fillRequested` دوباره ارزیابی می‌شوند تا override جامانده ممکن نباشد.
- **Keep-Awake:** `PARTIAL_WAKE_LOCK` با `acquire(6h)` و `release()` در توقف/`onStop`/`onDestroy`؛ فقط وقتی میرور به سطح ماشین متصل است. `FLAG_KEEP_SCREEN_ON` روی همان پنجرهٔ نامرئی ۱×۱ اعمال می‌شود (صفحه را نمی‌پوشاند تا محافظت untrusted-touch اندروید ۱۲+ فعال نشود).
- **نوتیفیکیشن:** چهار اکشن `توقف` / `چرخش` / `Fit/Fill` / `موزیک` با `PendingIntent.FLAG_IMMUTABLE | FLAG_UPDATE_CURRENT` و متن وضعیت زنده (`1280×720 • FIT`).
- **چرخش خودکار اختیاری:** با `auto_rotate` خاموش، اتصال/جدا شدن سطح دیگر جهت گوشی را عوض نمی‌کند.

### ۵) UI گوشی (`MainActivity.kt`)
- هدر `OSHub Mirror Pro` + نشان `v2.0` + `Manufacturer · Android X`.
- کارت وضعیت (منبع نصب + Shizuku، Mirror با رزولوشن/حالت/کیفیت، Accessibility، Overlay).
- کارت **داشبورد زنده**، کارت **صدای ماشین و بلوتوث**، بنر OEM، دکمه‌های ۰/کلاسیک/۱/۲/۳ + تنظیمات Android Auto + دکمهٔ قرمز **توقف** (فقط حین میرور).
- کارت **تنظیمات حرفه‌ای:** سگمنت Fit/Fill، سگمنت کیفیت Eco/Balanced/Ultra، سگمنت حساسیت ژست، و سه سوییچ Keep-Awake / چرخش افقی خودکار / کاهش نور صفحه.
- کارت **اجرای سریع برنامه‌ها** (فقط برنامه‌های نصب‌شده) + راهنمای گام‌به‌گام + یادداشت عیب‌یابی صادقانه.
- همهٔ Listenerها (Shizuku، سرویس، `MirrorPreferences`، تیکر ۱ ثانیه‌ای) در `onPause`/`onDestroy` حذف می‌شوند؛ `screenBrightness` و `FLAG_KEEP_SCREEN_ON` پنجرهٔ اپ در `onPause`/`onDestroy` به حالت عادی برمی‌گردند. `POST_NOTIFICATIONS` روی API 33+ و `MediaProjectionConfig.createConfigForDefaultDisplay()` روی API 34+ (در کلاس جداگانه برای عدم بارگذاری روی اندروید قدیمی‌تر) با fallback.
- Manifest: مجوزهای `MODIFY_AUDIO_SETTINGS` و `WAKE_LOCK`، و `<queries>` شامل intent `MAIN/LAUNCHER` + بسته‌های برنامه‌های میان‌بر.

### ۶) تأیید و تست (v2.0)

> هارنس تست‌های JVM در پوشهٔ `verify/` مخزن است و با `bash verify/run.sh` (پس از `gradle assembleDebug`) اجرا می‌شود: `MirrorTestRunner`، `CarTemplateTest` و `audit.py` (به‌همراه shim های کوچک `android.graphics.PointF` / `android.text.TextUtils` / `android.os.Binder` برای اجرای کلاس‌های واقعی بدون دستگاه).
- **تست منطق روی JVM:** `MirrorMath` (گوشی پرترهٔ 1080×2400 روی مانیتور عریض 1920×720، گوشی افقی 2400×1080 روی 1024×600، مانیتور مربعی 1000×1000، هر دو حالت FIT/FILL، مرکز، چهار گوشه، حفره‌های مرده در FIT، clamp لبه‌ها در FILL، تضمین بدون NaN/Inf/out-of-bounds، گارد ابعاد صفر/منفی/NaN) و `ShellQuote` (رفت‌وبرگشت واقعی از `/bin/sh -c` برای مسیرهای دارای فاصله، `'`، `$`، backtick، `;` و تلاش تزریق فرمان) — **۳۴۶٬۹۶۸ بررسی، ۰ خطا**.
- **تست اعتبارسنجی واقعی Car App Library 1.4.0 روی JVM:** ساخت دقیقاً همان `ActionStrip` (۴ اکشن عنوان‌دار) و `MapActionStrip` (۴ اکشن آیکونی) و `NavigationTemplate` و عبور از `validateOrThrow`؛ همراه با تست‌های منفی (۵ اکشن، اکشن عنوان‌دار در MapActionStrip، استایل غیرمجاز) — **۴۷ بررسی، ۰ خطا**.
- **بازبینی ایستای بایت‌کد:** پوشش `try/catch` همهٔ فراخوانی‌های حساس (`dispatchGesture`، `createVirtualDisplay`، `getMediaProjection`، `registerCallback`، `setSurface`/`resize`/`release`، `addView/updateViewLayout/removeView`، `AudioManager.*`، `startActivity`)، ترتیب ثبت callback پیش از ساخت `VirtualDisplay`، تک‌نسخه‌بودن `VirtualDisplay`، نبود `requestAudioFocus`/`AUDIOFOCUS` در سورس و بایت‌کد، `@Volatile` بودن `instance`، inline بودن ثابت‌های `AudioDeviceInfo.TYPE_*` — **۰ خطا**.
- **`gradle assembleDebug` + `lintDebug`:** صفر خطای کامپایل، صفر خطای Lint؛ هشدارهای باقی‌مانده فقط `SetTextI18n` (اپ فارسی‌محور با متن پویا)، `GradleDependency` (نسخهٔ بالاتر کتابخانه‌ها نیازمند compileSdk 35+ است) و `ExportedService` (الزامی برای `CarAppService` با intent-filter) هستند.
- **بازرسی باینری APK:** `apksigner verify` موفق (v2، امضای debug)، `testzip` سالم (۹۱۲ ورودی، ۴ فایل dex)، `aapt2 dump badging` → `com.oshub.mirror`، `versionCode=2`، `versionName=2.0-Pro`، `sdkVersion=26`، `targetSdkVersion=34`؛ `xmltree` → `foregroundServiceType=0x20 (mediaProjection)`، `MirrorForegroundService exported=false`، `MirrorCarAppService exported=true + NAVIGATION`، `TouchAccessibilityService BIND_ACCESSIBILITY_SERVICE`، پرووایدرهای Shizuku و FileProvider، `queries` و همهٔ مجوزها؛ همهٔ کلاس‌های جدید (`MirrorMath`، `MirrorPreferences`، `CarMediaController`، `ShellQuote`، `ScreenCaptureConfigCompat`، `ShizukuInstaller`، `MirrorCarAppService`، `MirrorForegroundService`، `TouchAccessibilityService`، `MainActivity`) و آیکون‌های برداری جدید در APK هستند.
- **آنچه فقط روی گوشی واقعی + هد‌یونیت قابل تأیید است:** رفتار واقعی Android Auto (نمایش MapActionStrip، رویدادهای `onScale`/Double-Tap، مسیر صوتی خودرو)، کارکرد Shizuku روی ROM خاص، اعمال `wm size` و بازگشت آن، مصرف باتری/نرخ فریم واقعی، و ظاهر UI روی دستگاه. این موارد در اینجا فقط از نظر قرارداد API و منطق بررسی شده‌اند.

---

---

## 🔨 ساخت APK با GitHub Actions

- روی شاخهٔ `main` پوش کن یا از تب **Actions → Build OSHub Mirror APK → Run workflow** (`workflow_dispatch`) اجرا کن.
- خروجی: آرتیفکت **`OSHub-Mirror-APK`** شامل `app/build/outputs/apk/debug/app-debug.apk` (نسخهٔ debug — نیازی به Keystore یا Secret ندارد).
- ورک‌فلو `android-actions/setup-android@v3` + `sdkmanager "platforms;android-34" "build-tools;34.0.0"` و `gradle/actions/setup-gradle@v4` با Gradle `8.7` را نصب می‌کند (JDK 17، AGP 8.5.2، Kotlin 1.9.24).

### بیلد محلی (اختیاری)

پیش‌نیاز: JDK 17، Android SDK با `platforms;android-34` و `build-tools;34.0.0`، Gradle 8.7.

```bash
gradle assembleDebug
# خروجی: app/build/outputs/apk/debug/app-debug.apk
```

---

## 📲 نصب و تست گام‌به‌گام

### گام ۰ — دیده‌شدن در Android Auto (یکی از دو روش)

**روش الف — ترفند Shizuku (KingInstaller) — دکمهٔ ★:** Shizuku را با **Wireless Debugging** (اندروید ۱۱+) نصب و روشن کن، بعد دکمهٔ **«★ ترفند Shizuku (KingInstaller)»** را بزن و اجازهٔ Shizuku را تأیید کن. اپ خودش:
1. `ACCESS_RESTRICTED_SETTINGS` (رفع قفل Restricted Settings برای Accessibility)، `SYSTEM_ALERT_WINDOW`، `POST_NOTIFICATIONS` و معافیت Doze را با `pm`/`cmd appops`/`cmd deviceidle` اعطا می‌کند،
2. Android Auto را force-stop می‌کند تا لیست برنامه‌هایش دوباره ساخته شود،
3. و بعد **پنجرهٔ نصب‌کنندهٔ سیستمی** را به‌عنوان UID 2000 (شل) باز می‌کند (اول binder مستقیم `startActivityAsUser`، بعد `am start` دقیق KingInstaller) با `EXTRA_INSTALLER_PACKAGE_NAME=com.android.vending` و `EXTRA_NOT_UNKNOWN_SOURCE=true`؛ تو فقط دکمهٔ «نصب/به‌روزرسانی» را تأیید می‌کنی.
   - در حین نصب مجدد، اندروید اپ را یک لحظه می‌بندد؛ طبیعی است. بعد از باز کردن دوباره، پیل «منبع نصب» باید سبز «آماده AA ✓» شود (`Installed by: com.android.vending` و `Requested by: com.google.android.packageinstaller`).
   - اگر پیل سبز شد، دکمهٔ ★ فقط «اعطای خودکار دسترسی‌ها + رفرش Android Auto» را انجام می‌دهد و **نگه‌داشتن (Long-press)** نصب مجدد کامل را اجرا می‌کند.
   - بعد از تأیید پنجرهٔ نصب، دکمهٔ **«🔄 رفرش دسترسی‌ها + Android Auto»** را بزن (force-stop + باز کردن تنظیمات برای Customize launcher).

**روش ب — نصب کلاسیک با پرچم Play Store (بهتر است روی سامسونگ و پیکسل):** دکمهٔ **«نصب کلاسیک»** را بزن، اجازهٔ «نصب برنامه‌های ناشناس» را بده و نصب را در پنجرهٔ نصب‌کنندهٔ سیستم تأیید کن. این روش با `FileProvider` APK فعلی را به نصب‌کننده می‌دهد، نصب‌کنندهٔ سیستمی را با `ComponentName` صریح باز می‌کند (بدون پنجرهٔ انتخاب) و پرچم‌های `EXTRA_INSTALLER_PACKAGE_NAME=com.android.vending` و `EXTRA_NOT_UNKNOWN_SOURCE=true` را می‌فرستد.

**روش ج — ترفند Root (فقط گوشی روت‌شده):** دکمهٔ **«ترفند Root»** همان دستور `am start` را با `su 2000 -c` اجرا می‌کند.

> 💡 بعد از هر بار نصب، یک بار **«🔄 رفرش دسترسی‌ها + Android Auto»** را بزن.

### گام‌های اصلی

1. **دکمهٔ ۲ — Accessibility:** در اپ OSHub Mirror دکمهٔ «۲. فعال‌سازی کنترل لمسی (Accessibility)» را بزن و سرویس **OSHub Mirror** را روشن کن.
   - ⚠️ **اندروید ۱۴ و ۱۵:** اگر کلید روشن‌کردن سرویس غیرفعال (Grayed) بود، برو به **تنظیمات اپ → OSHub Mirror → منوی سه‌نقطه → Allow restricted settings** (یا در صفحهٔ تنظیمات اپ در بخش Restricted settings) و بعد دوباره سرویس را روشن کن. این محدودیت خود اندروید برای اپ‌های خارج از فروشگاه است.
2. **دکمهٔ ۳ — Overlay:** دکمهٔ «۳. مجوز چرخش افقی خودکار (Overlay)» را بزن و **Display over other apps** را برای OSHub Mirror فعال کن. حالا به‌محض اتصال به مانیتور، گوشی خودکار افقی می‌شود.
3. **دکمهٔ ۱ — Mirror:** دکمهٔ «۱. شروع اشتراک‌گذاری صفحه (Mirror)» را بزن. در اندروید ۱۳+ اول اجازهٔ نوتیفیکیشن پرسیده می‌شود (برای نمایش وضعیت و دکمهٔ «توقف») و بعد پنجرهٔ ضبط صفحه را تأیید کن («شروع حالا» / «Entire screen»).
4. **اتصال به ماشین:** گوشی را با کابل USB به خودرو وصل کن و از منوی Android Auto وارد **OSHub Mirror** شو.
   - اگر اپ در منوی Android Auto دیده نشد: دکمهٔ **«باز کردن تنظیمات Android Auto (بررسی آیکون برنامه)»** را بزن (اگر Shizuku دسترسی داده باشد، اول Android Auto را force-stop می‌کند) و در **Developer settings → Unknown sources** را روشن کن. اگر کماکان دیده نشد، از **KingInstaller** یا **حالت کلاسیک** استفاده کن (حالت Allow all hosts در `createHostValidator()` برای همین نصب‌های sideload فعال است).
5. **روی مانیتور:** لمس = کلیک • کشیدن = اسکرول • کشیدن سریع = فلیک • دکمه‌های **«چرخش»** (روشن/خاموش کردن چرخش افقی؛ با ✓ وقتی فعال است)، **«بازگشت»** و **«خانه»** در نوار کنار تصویر هستند.

> 📱 **Android 14/15/16 — ضبط کل صفحه:** دکمهٔ ۱ روی اندروید ۱۴+ از `MediaProjectionConfig.createConfigForDefaultDisplay()` استفاده می‌کند تا به‌جای انتخابگر «یک اپ»، **کل صفحهٔ گوشی** ضبط شود (اگر دستگاه این API را نداشته باشد، به روش معمول برمی‌گردد).

> 💡 **Android 14+ و MediaProjection:** اندروید ۱۴ اجازه می‌دهد هر «مجوز ضبط صفحه» فقط برای **یک نشست** استفاده شود. اگر از منوی مانیتور خارج شوی، تصویر جای خود محفوظ است و با برگشت دوباره وصل می‌شود؛ اما اگر دکمهٔ «توقف» را بزنی یا اشتراک‌گذاری را از نوار وضعیت گوشی قطع کنی، برای شروع مجدد کافی است دوباره دکمهٔ ۱ را بزنی.
>
> ⚠️ **مصرف باتری/داده:** تا وقتی Mirror فعال است سرویس Foreground روشن است؛ بعد از استفاده حتماً از دکمهٔ «توقف» (اپ یا نوتیفیکیشن) استفاده کن.

---

## 📱 سازگاری اندروید ۱۰ تا ۱۶ (Shizuku / Classic) — ماتریس برندها

| برند / ROM | نکتهٔ کلیدی |
| --- | --- |
| **سامسونگ (One UI 15/16)** | اول **نصب کلاسیک با پرچم Play Store** را امتحان کن؛ Knox مسیر Shizuku را محدود می‌کند. |
| **شیائومی / ردمی / پوکو (MIUI/HyperOS)** | در Developer Options گزینه‌های **Install via USB** و **USB debugging (Security settings)** را روشن کن. |
| **وان‌پلاس / اوپو / ریلمی** | در Developer Options گزینهٔ **Disable permission monitoring** را روشن کن. |
| **پیکسل / آنر / ناتینگ / سایر** | Shizuku را با **Wireless Debugging** روشن کن و **Unknown sources** را در Developer Settings اندروید اتو فعال کن. |

- **پیل‌های وضعیت:** «منبع نصب» هم `Installed by` (`installingPackageName`) و هم `Requested by` (`initiatingPackageName`) را نشان می‌دهد. اگر نصب‌کننده `com.android.vending` باشد ولی آغازگر `com.android.shell` بماند (نتیجهٔ `pm install -i`)، پیل قرمز `shell ✗` می‌شود چون Android Auto 17.7+ آن را همیشه رد می‌کند؛ پیل سبز «آماده AA ✓» فقط وقتی است که آغازگر Play Store یا `com.google.android.packageinstaller`/نصب‌کنندهٔ سیستمی باشد.
- **دستورهای خودکار Shizuku (قبل از نصب):** `cmd appops set <pkg> ACCESS_RESTRICTED_SETTINGS allow`، `cmd appops set <pkg> SYSTEM_ALERT_WINDOW allow`، `pm grant <pkg> android.permission.POST_NOTIFICATIONS`، `cmd deviceidle whitelist +<pkg>`، `am force-stop com.google.android.projection.gearhead`.
- **ترتیب امن:** همهٔ این دستورها **قبل از** باز شدن پنجرهٔ نصب سیستمی اجرا می‌شوند.
- **تست واقعی:** کامپایل، تست‌های JVM، lint و ساختار Manifest/APK تأیید شده است، اما رفتار نهایی Shizuku و Android Auto باید روی گوشی و هد‌یونیت واقعی تست شود.

---

## 🐞 باگ‌های رفع‌شده نسبت به پیش‌نویس اولیه (v1.0)

این پروژه ادغام دو پیش‌نویس است؛ همهٔ خطاهای واقعی زیر شناسایی و رفع شد:

### بیلد و منابع (Resource Linking)
1. **`strings.xml` وجود نداشت** ولی Manifest و `accessibility_service_config.xml` به `@string/app_name` ارجاع می‌دادند → خطای AAPT resource linking. ساخته شد با `app_name` و `accessibility_description`.
2. **تم و ظاهر:** `Theme.OSHubMirror` (بر پایهٔ `Theme.MaterialComponents.DayNight.NoActionBar` با پس‌زمینه/نوار وضعیت/ناوبری `#080B14` و رنگ‌های سایان `#22D3EE` / بنفش `#8B5CF6`) اضافه شد.
3. **آیکون لانچر نبود** (`android:icon` تعریف نشده بود) → `ic_launcher.xml` برداری با گرادیان سایان→بنفش و آیکون مانیتور ساخته و به‌عنوان `icon` و `roundIcon` وصل شد.
4. **آیکون‌های Car App و نوتیفیکیشن** (`ic_rotate`, `ic_back`, `ic_home`, `ic_notification`, `ic_stop`) اضافه شدند.

### Android 14 / 15 — MediaProjection و Foreground Service
5. **کرش `MissingForegroundServiceTypeException`:** در پیش‌نویس `startForeground(101, notification)` دو‌آرگومانی بود؛ روی `targetSdk 34` باید نوع سرویس صریحاً پاس شود → اکنون روی API 29+ از `startForeground(..., ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)` استفاده می‌شود.
6. **ترتیب `registerCallback` و `Handler`:** کال‌بک `MediaProjection.Callback` حالا **قبل از** `createVirtualDisplay` و با `Handler(Looper.getMainLooper())` ثبت می‌شود (الزام اندروید ۱۴) و در teardown با `unregisterCallback` آزاد می‌شود (بدون نشتی). در `onStop` با بررسی identity از double-stop/کرش جلوگیری شده است.
7. **محدودیت یک `VirtualDisplay` در هر مجوز اندروید ۱۴:** پیش‌نویس در `detachSurface` دیسپلی را release و در `attachSurface` دوباره `createVirtualDisplay` می‌کرد → `IllegalStateException` وقتی کاربر از اپ مانیتور خارج و دوباره وارد می‌شود. اکنون یک VirtualDisplay برای هر MediaProjection ساخته می‌شود و برای سطح جدید فقط `resize()` + `setSurface()` انجام می‌شود (با بررسی `surface.isValid` و try/catch)؛ release فقط در توقف کامل.
8. **نشتی/عدم آزادسازی `Surface` میزبان:** طبق مستندات Car App Library هر `Surface` دریافتی باید `release()` شود؛ حالا در `detachSurface` و هنگام جایگزینی سطح با سطح جدید آزاد می‌شود.
9. **`START_STICKY` خطرناک:** با ری‌استارت سرویس در پس‌زمینه با intent خالی، `startForeground` می‌تواند روی اندروید ۱۲+/۱۴ `ForegroundServiceStartNotAllowedException` بدهد و پیش‌نویس پس از `startForeground` بدون داده هم سرویس را رها می‌کرد. اکنون همیشه `START_NOT_STICKY` است و نبود مجوز معتبر → پاک‌سازی کامل و `stopSelf()`.
10. **`getMediaProjection` بدون محافظ:** روی اندروید ۱۴ (توکن تکراری یا FGS نامعتبر) `SecurityException` می‌دهد → داخل try/catch و توقف تمیز سرویس.
11. **`POST_NOTIFICATIONS` (اندروید ۱۳+):** پیش‌نویس هیچ‌جا درخواست نمی‌کرد → اکنون قبل از شروع سرویس درخواست می‌شود و در صورت رد شدن با Toast فارسی اطلاع می‌دهد.
12. **اکشن «توقف»:** پیش‌نویس هیچ راه توقفی نداشت. اکنون نوتیفیکیشن اکشن «توقف» با `PendingIntent.FLAG_IMMUTABLE or FLAG_UPDATE_CURRENT` (الزام اندروید ۱۲+) دارد، `ACTION_STOP` در سرویس هندل می‌شود و دکمهٔ «توقف اشتراک‌گذاری صفحه» در اپ هم اضافه شده است.
13. **`android:stopWithTask="false"`** برای سرویس Mirror اضافه شد تا با swipe اپ از Recents، اشتراک‌گذاری قطع نشود.

### دقت لمسی و ژست‌ها (AccessibilityService)
14. **ابعاد اشتباه صفحه:** استفاده از `resources.displayMetrics` (که نوارهای سیستم را کم می‌کند و روی API 30+ اندازهٔ پنجرهٔ اپ را می‌دهد) باعث خطای لمس می‌شد → اکنون `WindowManager.maximumWindowMetrics.bounds` روی API 30+ و `getRealMetrics` روی API 26–29.
15. **حاشیه‌های مشکی (Letterbox/Pillarbox):** نگاشت دقیق مختصات مانیتور → گوشی با `scale = min(carW/phoneW, carH/phoneH)` و offset وسط‌چین؛ لمس روی نوار مشکی نادیده گرفته می‌شود. `onClick` هم از همین نگاشت رد می‌شود (پیش‌نویس نسبت ساده و بدون حاشیه می‌فرستاد).
16. **اسکرول پرش‌دار/نادرست:** پیش‌نویس برای هر `onScroll` خام (دلتای کوچک هر فریم) یک سوایپ ۱۸۰ms از وسط صفحه می‌فرستاد → لرزش و اسکرول خراب. اکنون دلتاها در واحد پیکسل گوشی جمع می‌شوند، با آستانهٔ لغزش (~۸dp) و throttle مبتنی بر «ژست در حال اجرا» به سوایپ‌های کوتاه و نرم (۶۰–۲۴۰ms) تبدیل می‌شوند؛ باقی‌مانده بعد از توقف انگشت (۸۰ms) یا اتمام ژست قبلی flush می‌شود.
17. **جهت اشتباه اسکرول:** علامت `onScroll` مطابق `GestureDetector` است (مثبت = انگشت به چپ/بالا رفته)، پس جابه‌جایی انگشت = `-distance`؛ `end = start − delta` با clamp داخل صفحه. (`onFling` طبق `GestureDetector` در جهت حرکت انگشت است.)
18. **`onFling` اصلاً پیاده نشده بود:** حالا فلیک به سوایپ سریع هم‌جهت (۶۰–۱۱۰ms) با طول متناسب با سرعت و محدود به ۴۲٪ صفحه تبدیل می‌شود.
19. **ایمنی `dispatchGesture`:** بررسی null/متناهی بودن مختصات، try/catch، کال‌بک `GestureResultCallback` برای مدیریت لغو و آزاد کردن قفل «ژست در حال اجرا»، `@Volatile` روی `instance` و پاک‌سازی در `onUnbind`/`onDestroy`.
20. **`accessibility_service_config.xml`:** افزودن `accessibilityFeedbackType="feedbackGeneric"`، `notificationTimeout="100"`، `accessibilityEventTypes="typeWindowStateChanged"` و ارجاع `description` به `@string/accessibility_description`؛ `canRetrieveWindowContent` عمداً فعال نیست (حداقل دسترسی).

### Android Auto / Car App Library 1.4.0
21. **دکمه‌های متنی خالی → آیکون+عنوان:** در `NavigationTemplate` (نسخه ۱.۴.۰) `ACTIONS_CONSTRAINTS_NAVIGATION` برابر است با `maxActions = 4`، `maxCustomTitles = 4` و `TEXT_AND_ICON`؛ هر ۳ اکشن «چرخش»، «بازگشت» و «خانه» حالا هم آیکون برداری (`CarIcon.Builder(IconCompat.createWithResource(...))`) و هم عنوان فارسی کوتاه دارند (سازگار با هد‌یونیت‌های قدیمی‌تر و عریض/باریک).
22. **آپدیت زندهٔ دکمهٔ چرخش:** پس از `toggleForceLandscape()` متد `invalidate()` صدا زده می‌شود و عنوان دکمه به «چرخش ✓» تغییر می‌کند.
23. **ابعاد سطح در اسکرول:** `surfaceWidth/surfaceHeight` از `SurfaceContainer` در هر `onSurfaceAvailable` (شامل تغییر اندازه/DPI) به‌روزرسانی و به `performScrollOnCar`/`performFlingOnCar` پاس داده می‌شود.
24. **`createHostValidator()`:** با `HostValidator.ALLOW_ALL_HOSTS_VALIDATOR` برای نصب sideload (KingInstaller/Shizuku/Unknown sources).

### Overlay چرخش افقی
25. **قفل چرخش افقی کامل:** مجوز `SYSTEM_ALERT_WINDOW`، دکمهٔ سوم، وضعیت زندهٔ Overlay، فعال‌سازی خودکار در `attachSurface` (فقط با مجوز) و غیرفعال‌سازی خودکار در `detachSurface`/`onDestroy`؛ `removeView` داخل try/catch؛ `TYPE_APPLICATION_OVERLAY` (minSdk=26) و ثبت وضعیت با listener به `MainActivity`.

### UI و Manifest
26. **بازطراحی UI:** صفحهٔ دارک نئونی RTL با کارت وضعیت زنده (۳ پیل سبز/خاکستری برای Mirror، Accessibility، Overlay)، ۳ دکمهٔ شماره‌دار، دکمهٔ توقف پویا (فقط وقتی Mirror فعال است)، راهنمای ۵ مرحله‌ای و یادآوری «Allow restricted settings» اندروید ۱۴+؛ به‌روزرسانی زنده با listener سرویس و `onResume`.
27. **Manifest:** `supportsRtl="true"`، `android:label` برای سرویس Accessibility، `exported` صریح همهٔ کامپوننت‌ها، `<uses-feature android:name="android.hardware.type.automotive" android:required="false"/>` و `androidx.car.app.minCarApiLevel = 5`.

### Gradle و GitHub Actions
28. **ورک‌فلو ناقص:** پیش‌نویس `setup-gradle@v3` بدون تضمین حضور `platforms;android-34` و `build-tools;34.0.0` بود → اکنون `android-actions/setup-android@v3` + `sdkmanager` صریح + `gradle/actions/setup-gradle@v4` با `gradle-version: '8.7'` + `gradle assembleDebug --stacktrace --no-daemon` + خلاصه در `$GITHUB_STEP_SUMMARY` + `if-no-files-found: error`.
29. **سازگاری نسخه‌ها:** AGP `8.5.2` + Gradle `8.7` + Kotlin `1.9.24` + JDK 17 + `compileSdk/targetSdk 34` + `minSdk 26` + `core-ktx 1.13.1` + `appcompat 1.7.0` + `material 1.12.0` + `androidx.car.app:app 1.4.0` (همه با compileSdk 34 سازگارند؛ `AppCompatActivity` متد `registerForActivityResult` را از `androidx.activity` دارد).
30. **دقت بیشتر لمس روی اندروید ۱۴+:** استفاده از `MediaProjection.Callback.onCapturedContentResize(width, height)` برای دریافت ابعاد دقیق محتوای ضبط‌شده (همراه با چرخش گوشی) و ترجیح آن به `maximumWindowMetrics` در نگاشت لمس؛ اگر هنوز گزارش نشده باشد به اندازهٔ واقعی نمایشگر برمی‌گردد.
31. **مقاوم‌سازی شروع سرویس:** `ContextCompat.startForegroundService` و کل `onStartCommand` داخل try/catch تا خطاهایی مثل `ForegroundServiceStartNotAllowedException` یا `SecurityException` هرگز اپ را کرش نکنند؛ پنجرهٔ نامرئی Overlay به ۱×۱ تغییر کرد (برخی ROMها پنجرهٔ ۰×۰ را رد می‌کنند) و اندازهٔ آن با try/catch مدیریت می‌شود.

---

## ⚠️ محدودیت‌های شناخته‌شده و نکات صادقانه

- **صدا (Pro):** Android Auto اجازهٔ تزریق مستقیم صدا را به اپ‌های ناوبری نمی‌دهد؛ صدای گوشی (موزیک، یوتیوب، مسیریاب، تلگرام و…) از طریق بلوتوث یا کانال صدای Android Auto پخش می‌شود. اپ فقط **کلیدهای مدیا، ولوم، سکوت و تشخیص مسیر صوتی** را فراهم می‌کند و هرگز Audio Focus نمی‌گیرد تا پخش شما قطع نشود. اگر خروجی خارجی متصل نباشد، کارت صدا کهربایی می‌شود و دکمهٔ تنظیمات بلوتوث را نشان می‌دهد.
- **FILL (Pro):** بدون حاشیه شدن نیازمند هم‌ترازی نسبت‌تصویر است که از طریق `wm size` روی **Shizuku با دسترسی اعطاشده** انجام می‌شود؛ در طول میرور گوشی موقتاً همان نسبت مانیتور را می‌گیرد و با توقف/جدا شدن سطح/تغییر به FIT خودکار `wm size reset` می‌شود (پرچم ایمنی کرش در SharedPreferences هم دارد). بدون Shizuku، FILL به FIT برمی‌گردد. اگر ROM شما `wm size` را رد کند، باز هم FIT می‌ماند.
- **Long-Press روی مانیتور:** `SurfaceCallback` در Car App Library 1.4.0 رویداد touch-down/up ندارد، بنابراین نگه‌داشتن انگشت گزارش نمی‌شود؛ Long-Press با **سه لمس سریع پشت‌سرهم روی یک نقطه** فعال می‌شود و همگام با گزارش هاست‌های جدیدتر از `performLongPressOnCar` آماده است.
- **Pinch:** `onScale` از **Car API level 5+** ارسال می‌شود و برخی خودروها ممکن است آن را نفرستند؛ ژست دو‌انگشتی فقط تا وقتی هاست رویداد می‌فرستد کار می‌کند.
- **نکتهٔ صادقانهٔ تست:** همهٔ منطق `MirrorMath` و قوانین `car-app 1.4.0` روی JVM تست شده و APK بازرسی کامل باینری شده است، اما آزمایش نهایی رفتار روی گوشی واقعی (اندروید ۱۵/۱۶) و هد‌یونیت واقعی — مخصوصاً Shizuku، `wm size`، `onScale`، MapActionStrip و مسیر صدای خودرو — همچنان لازم است.

- **نصب خودکار با Shizuku:** نیاز به نصب و اجرای Shizuku (با Wireless Debugging) و دادن دسترسی به OSHub Mirror دارد. روی بعضی ROMها (به‌ویژه سامسونگ با Knox) Shizuku ممکن است کار نکند؛ آن‌جا **نصب کلاسیک** را امتحان کن.
- **`initiatingPackageName`:** از نسخهٔ 2.1-Pro نصب خاموش `pm install -i` به‌کلی حذف شده چون `initiatingPackageName = com.android.shell` می‌گذاشت و Android Auto 17.7+ آن را رد می‌کند (و Unknown sources برای اپ‌های TEMPLATE/PROJECTION کافی نیست). اپ همیشه پنجرهٔ نصب‌کنندهٔ سیستمی را با پرچم Play Store باز می‌کند.
- **نصب کلاسیک:** پرچم‌های `EXTRA_INSTALLER_PACKAGE_NAME` / `EXTRA_NOT_UNKNOWN_SOURCE` را به نصب‌کنندهٔ سیستم می‌فرستد؛ اینکه نصب‌کننده آن را ثبت کند به ROM بستگی دارد (روی سامسونگ One UI ۱۶ معمولاً کار می‌کند).
- **اندروید اتو برای اپ‌های sideload:** گوگل در Android Auto اپ‌های خارج از Play را به‌صورت پیش‌فرض در منوی ماشین نشان نمی‌دهد؛ **Unknown sources** در Developer settings یا ابزارهایی مثل **KingInstaller / Shizuku** لازم است. خودِ اپ با `ALLOW_ALL_HOSTS_VALIDATOR` آمادهٔ هر هد‌یونیت است.
- **قفل چرخش افقی با Overlay:** این روش (پنجرهٔ نامرئی با `screenOrientation = LANDSCAPE`) روی اکثر اندرویدها کار می‌کند اما رفتار آن به سازندهٔ ROM وابسته است؛ اگر روی دستگاهی اعمال نشد، Overlay وضعیت «فعال» را نشان می‌دهد ولی ممکن است سیستم چرخش را نپذیرد — در این حالت گوشی را با چرخش خودکار در حالت افقی نگه دار (یا Rotate در تنظیمات سریع).
- **`onClick` / `onScroll` / `onFling` روی `NavigationTemplate`:** فقط با **Car API level 5+** (یعنی اندروید اتو نسبتاً جدید و `minCarApiLevel = 5` در Manifest) ارسال می‌شوند و برخی خودروها/هد‌یونیت‌ها ممکن است هیچ‌کدام را ارسال نکنند (طبق مستندات رسمی: «This method may not be called in some car systems»). در آن صورت دکمه‌های «چرخش/بازگشت/خانه» همچنان کار می‌کنند.
- **کیفیت تصویر / نرخ فریم:** `VirtualDisplay` با `VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR` ابعاد سطح ماشین را می‌گیرد؛ روی مانیتورهای با رزولوشن بالا ممکن است مصرف CPU/باتری بیشتر شود.
- **نسخهٔ debug:** APK آرتیفکت با کلید debug امضا می‌شود (برای تست و نصب مستقیم کافی است؛ برای انتشار در Play باید keystore و release build اضافه شود).
- **اندروید ۱۴+:** برای هر نشست ضبط صفحه، تأیید کاربر لازم است (یک بار در هر بار زدن دکمهٔ ۱).

---

## 🩺 عیب‌یابی سریع

| علامت | راه‌حل |
| --- | --- |
| لمس/اسکرول روی مانیتور کار نمی‌کند | پیل «کنترل لمسی (Accessibility)» در اپ باید سبز باشد؛ سرویس را در Accessibility روشن کن. اگر روی اندروید ۱۴+ کلید خاکستری است: App Info → منوی سه‌نقطه → Allow restricted settings. |
| تصویر روی مانیتور سیاه است | اول دکمهٔ ۱ را بزن و مجوز ضبط صفحه را تأیید کن، سپس در Android Auto وارد OSHub Mirror شو. اگر بعد از «توقف» دوباره شروع کرده‌ای، یک بار از اپ مانیتور خارج و دوباره وارد شو. |
| صفحه گوشی افقی نمی‌شود | پیل «چرخش افقی (Overlay)» باید سبز باشد؛ در دکمهٔ ۳ مجوز Display over other apps را بده. |
| اپ در منوی Android Auto نیست | دکمهٔ ۰ (Shizuku) یا «نصب کلاسیک با پرچم Play Store»، بعد «باز کردن تنظیمات Android Auto» → Developer settings → Unknown sources. |
| پیل منبع نصب «عادی» است | یکی از دو روش گام ۰ را بزن؛ اگر Shizuku آماده است دکمهٔ ۰، وگرنه «نصب کلاسیک». |
| نصب خودکار Shizuku خطا داد | پیام خطای Toast کد/متن `pm` را نشان می‌دهد؛ اول Shizuku در حال اجرا و دسترسی‌داده‌شده باشد، سپس دوباره بزن یا «نصب کلاسیک» را امتحان کن. |
| نوتیفیکیشن وضعیت دیده نمی‌شود | اجازهٔ نوتیفیکیشن OSHub Mirror را در تنظیمات اپ فعال کن (اندروید ۱۳+). |
| بعد از قطع از نوار وضعیت گوشی، تصویر برنگشت | دکمهٔ ۱ را دوباره بزن (اندروید ۱۴ اجازهٔ ضبط را یک‌بارمصرف می‌کند). |
| صدای برنامه‌های گوشی از بلندگوی ماشین نمی‌آید | کارت «صدای ماشین و بلوتوث» را ببین: باید بلوتوث A2DP/SCO یا USB/Android Auto وصل باشد؛ اگر فقط بلندگوی گوشی است دکمهٔ «اتصال بلوتوث خودرو» را بزن و در خودرو حالت Bluetooth Audio را فعال کن. |
| FILL فعال است ولی تصویر هنوز حاشیهٔ مشکی دارد | پیل Shizuku باید دسترسی‌داده‌شده باشد و گوشی در حالت افقی باشد؛ اگر Shizuku نباشد یا `wm size` رد شود، FILL به FIT برمی‌گردد (در داشبورد «FILL — نیاز به Shizuku» نمایش داده می‌شود). |
| بعد از کرش، رزولوشن گوشی عوض شده مانده | اپ را باز کن؛ در `MainActivity.onCreate` پرچم ایمنی پاک می‌شود و `wm size reset` اجرا می‌شود (با Shizuku فعال). در غیر این صورت: `adb shell wm size reset` یا در Shizuku دستور `wm size reset` را اجرا کن. |
| دابل‌تاپ یا pinch روی مانیتور کار نمی‌کند | Double-Tap باید دو لمس سریع در یک نقطه باشد (≤۰٫۳ ثانیه)؛ Pinch به پشتیبانی هاست از `onScale` نیاز دارد (Car API 5+). Long-Press با سه لمس سریع فعال می‌شود. |

---

## English summary

**OSHub Mirror** is an Android Auto mirroring app (Kotlin, minSdk 26 / targetSdk 34, Car App Library 1.4.0) that:

- Mirrors the phone screen onto the Android Auto head-unit surface using a `mediaProjection` foreground service (Android 14+ compliant: explicit FGS type, callback registered before `createVirtualDisplay`, one VirtualDisplay per consent, `FLAG_IMMUTABLE` PendingIntents, `START_NOT_STICKY`).
- Injects taps, smooth accumulated scroll swipes and flings via `AccessibilityService.dispatchGesture`, mapping car-surface coordinates to the captured content size (exact `onCapturedContentResize` on Android 14+, real display size via `maximumWindowMetrics` on API 30+ / `getRealMetrics` below) while correctly ignoring letterbox/pillarbox black bars.
- Optionally forces landscape rotation with a 1×1 transparent overlay window (`SYSTEM_ALERT_WINDOW`), auto-enabled when the car surface is attached and toggled by the «چرخش» button.
- Exposes a sleek dark neon Persian/RTL phone UI with live status pills for install source (showing both `Installed by` / `installingPackageName` and `Requested by` / `initiatingPackageName`, red `shell ✗` when `com.android.shell` is the initiator and green `آماده AA ✓` only when the real Android Auto rule passes), Mirror / Accessibility / Overlay, the «راهنما و تنظیمات مخصوص برند گوشی» card (all brands, current phone first with `⭐ گوشی شما`), the «راهنما و تنظیمات مخصوص نسخهٔ اندروید» card (Android 8–9 through 17, current version first with `⭐ نسخهٔ گوشی شما`), one-tap settings shortcuts (Developer options, Install unknown apps, App info / Restricted Settings, Battery, Android Auto), the KingInstaller self-install buttons — «★ ترفند Shizuku (KingInstaller)» (direct `IActivityTaskManager.startActivityAsUser` binder via `ShizukuBinderWrapper`, then exact KingInstaller `am start` through Shizuku shell), «نصب کلاسیک» (explicit system installer `ComponentName` + `FileProvider` + `EXTRA_INSTALLER_PACKAGE_NAME` + `EXTRA_NOT_UNKNOWN_SOURCE`, no chooser), «ترفند Root» (`su 2000 -c` same `am start`), and «🔄 رفرش دسترسی‌ها + Android Auto» (`am force-stop` + settings) — with zero `pm install -i` anywhere, plus buttons 1/2/3 (with `MediaProjectionConfig.createConfigForDefaultDisplay()` on Android 14–16), a contextual Stop button, and the Android 14+ «Allow restricted settings» guide.

**Pro v2.0** adds: an audio/Bluetooth card with media transport keys (play/pause, next, previous), mute and music volume control, live audio-route detection (Bluetooth A2DP/SCO/BLE, USB, wired, AUX, speaker) and a Bluetooth-settings shortcut — with zero audio-focus requests so the user's music is never paused; a `NavigationTemplate` with a 4-action titled `ActionStrip` (rotate / music / back / home) and a 4-action icon-only `MapActionStrip` (Fit-Fill / previous / next / mute), all validated against car-app 1.4.0 `ACTIONS_CONSTRAINTS_NAVIGATION` / `ACTIONS_CONSTRAINTS_MAP`; `MirrorMath` as the single source of truth for FIT (letterbox) and FILL (center-crop, Shizuku `wm size` aspect alignment with automatic restore and crash-safe flag) touch mapping plus double-tap, 550 ms long-press (triple quick tap), throttled two-stroke pinch on `onScale`, scroll/fling and NORMAL/FAST sensitivity; quality/FPS profiles (Eco 720p / Balanced 1080p / Ultra native) that resize the single VirtualDisplay; keep-awake (`PARTIAL_WAKE_LOCK` with 6 h guard + `FLAG_KEEP_SCREEN_ON` on the 1×1 overlay) and optional in-app screen dimming restored cleanly; a live dashboard (resolution, mode, quality, car surface, source refresh rate, uptime, audio); a quick-launch strip for installed car/media apps; notification actions (stop / rotate / Fit-Fill / music); v2.0-Pro UI; and the same 31 v1.0 bug fixes. Verified with JVM unit tests (MirrorMath 346,968 checks + ShellQuote shell round-trips; real car-app 1.4.0 template validation 47 checks), a bytecode/source contract audit, `assembleDebug` + `lintDebug` (0 errors) and full APK inspection.

Build: push to `main` or run **Actions → Build OSHub Mirror APK** → download artifact **`OSHub-Mirror-APK`** (`app/build/outputs/apk/debug/app-debug.apk`).
