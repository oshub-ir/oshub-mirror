# OSHub Mirror 📺🚗

آینهٔ صفحهٔ گوشی روی مانیتور ماشین (Android Auto) با **کنترل لمسی بدون روت**، **قفل خودکار چرخش افقی** و **محاسبهٔ دقیق حاشیه‌های مشکی (Letterbox / Pillarbox)**.

<img alt="Android Auto" src="https://img.shields.io/badge/Android-Auto-22D3EE" /> <img alt="minSdk" src="https://img.shields.io/badge/minSdk-26-8B5CF6" /> <img alt="targetSdk" src="https://img.shields.io/badge/targetSdk-34-22C55E" />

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
        │       └── accessibility_service_config.xml
        └── java/com/oshub/mirror/
            ├── MainActivity.kt          # UI دارک نئونی + ۳ وضعیت زنده + ۳ دکمه + توقف
            ├── MirrorForegroundService.kt  # MediaProjection + VirtualDisplay + Overlay چرخش
            ├── TouchAccessibilityService.kt # تاچ/اسکرول/فلیک دقیق با Letterbox Mapping
            └── MirrorCarAppService.kt   # CarAppService دستهٔ Navigation + NavigationTemplate
```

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

1. **دکمهٔ ۲ — Accessibility:** در اپ OSHub Mirror دکمهٔ «۲. فعال‌سازی کنترل لمسی (Accessibility)» را بزن و سرویس **OSHub Mirror** را روشن کن.
   - ⚠️ **اندروید ۱۴ و ۱۵:** اگر کلید روشن‌کردن سرویس غیرفعال (Grayed) بود، برو به **تنظیمات اپ → OSHub Mirror → منوی سه‌نقطه → Allow restricted settings** (یا در صفحهٔ تنظیمات اپ در بخش Restricted settings) و بعد دوباره سرویس را روشن کن. این محدودیت خود اندروید برای اپ‌های خارج از فروشگاه است.
2. **دکمهٔ ۳ — Overlay:** دکمهٔ «۳. مجوز چرخش افقی خودکار (Overlay)» را بزن و **Display over other apps** را برای OSHub Mirror فعال کن. حالا به‌محض اتصال به مانیتور، گوشی خودکار افقی می‌شود.
3. **دکمهٔ ۱ — Mirror:** دکمهٔ «۱. شروع اشتراک‌گذاری صفحه (Mirror)» را بزن. در اندروید ۱۳+ اول اجازهٔ نوتیفیکیشن پرسیده می‌شود (برای نمایش وضعیت و دکمهٔ «توقف») و بعد پنجرهٔ ضبط صفحه را تأیید کن («شروع حالا» / «Entire screen»).
4. **اتصال به ماشین:** گوشی را با کابل USB به خودرو وصل کن و از منوی Android Auto وارد **OSHub Mirror** شو.
   - اگر اپ در منوی Android Auto دیده نشد: در گوشی وارد **Android Auto → تنظیمات → نسخهٔ Android Auto** شو (۷ بار بزن تا Developer mode فعال شود)، سپس از منوی سه‌نقطه **Developer settings → Unknown sources** را روشن کن. اگر کماکان دیده نشد، از **KingInstaller** یا **Shizuku** برای نصب/ثبت اپ در Android Auto استفاده کن (حالت Allow all hosts در `createHostValidator()` برای همین نصب‌های sideload فعال است).
5. **روی مانیتور:** لمس = کلیک • کشیدن = اسکرول • کشیدن سریع = فلیک • دکمه‌های **«چرخش»** (روشن/خاموش کردن چرخش افقی؛ با ✓ وقتی فعال است)، **«بازگشت»** و **«خانه»** در نوار کنار تصویر هستند.

> 💡 **Android 14+ و MediaProjection:** اندروید ۱۴ اجازه می‌دهد هر «مجوز ضبط صفحه» فقط برای **یک نشست** استفاده شود. اگر از منوی مانیتور خارج شوی، تصویر جای خود محفوظ است و با برگشت دوباره وصل می‌شود؛ اما اگر دکمهٔ «توقف» را بزنی یا اشتراک‌گذاری را از نوار وضعیت گوشی قطع کنی، برای شروع مجدد کافی است دوباره دکمهٔ ۱ را بزنی.
>
> ⚠️ **مصرف باتری/داده:** تا وقتی Mirror فعال است سرویس Foreground روشن است؛ بعد از استفاده حتماً از دکمهٔ «توقف» (اپ یا نوتیفیکیشن) استفاده کن.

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
| اپ در منوی Android Auto نیست | Developer settings → Unknown sources (یا KingInstaller / Shizuku). |
| نوتیفیکیشن وضعیت دیده نمی‌شود | اجازهٔ نوتیفیکیشن OSHub Mirror را در تنظیمات اپ فعال کن (اندروید ۱۳+). |
| بعد از قطع از نوار وضعیت گوشی، تصویر برنگشت | دکمهٔ ۱ را دوباره بزن (اندروید ۱۴ اجازهٔ ضبط را یک‌بارمصرف می‌کند). |

---

## English summary

**OSHub Mirror** is an Android Auto mirroring app (Kotlin, minSdk 26 / targetSdk 34, Car App Library 1.4.0) that:

- Mirrors the phone screen onto the Android Auto head-unit surface using a `mediaProjection` foreground service (Android 14+ compliant: explicit FGS type, callback registered before `createVirtualDisplay`, one VirtualDisplay per consent, `FLAG_IMMUTABLE` PendingIntents, `START_NOT_STICKY`).
- Injects taps, smooth accumulated scroll swipes and flings via `AccessibilityService.dispatchGesture`, mapping car-surface coordinates to the captured content size (exact `onCapturedContentResize` on Android 14+, real display size via `maximumWindowMetrics` on API 30+ / `getRealMetrics` below) while correctly ignoring letterbox/pillarbox black bars.
- Optionally forces landscape rotation with a 1×1 transparent overlay window (`SYSTEM_ALERT_WINDOW`), auto-enabled when the car surface is attached and toggled by the «چرخش» button.
- Exposes a sleek dark neon Persian/RTL phone UI with live status pills for Mirror / Accessibility / Overlay, the 3 permission buttons, a contextual Stop button, and the Android 14+ «Allow restricted settings» guide.

Build: push to `main` or run **Actions → Build OSHub Mirror APK** → download artifact **`OSHub-Mirror-APK`** (`app/build/outputs/apk/debug/app-debug.apk`).
