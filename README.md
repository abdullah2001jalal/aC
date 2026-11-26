# ProDocScanner — تطبيق أندرويد احترافي لمسح المستندات والهويات

مشروع أندرويد متكامل (Kotlin + CameraX + ONNX Runtime + TensorFlow Lite + OpenCV) مُجهّز للبناء التلقائي عبر **GitHub Actions**.

## محتويات الحزمة
- `app/src/main/assets/`:
  - `lens/models/mnv2_ep42_wb_quant.ort` — نموذج الذكاء الاصطناعي لكشف حواف الورقة والمستندات والهويات (`1×256×256×3 → 1×256×256×1`).
  - `lens/models/triclass_doc_classifier.ort` — مُصنّف ONNX ثلاثي الفئات لاختيار الفلتر الأنسب تلقائياً.
  - `clf_model.tflite` — مُصنّف TensorFlow Lite مدمج للتحقق المزدوج.
- `vendor/original-libs/arm64-v8a/`:
  - نسخة كاملة من المكتبات الأصلية (`31` ملف `.so`) من الأرشيف الأصلي للرجوع البحثي دون أن تتسبب بتضارب `libc++_shared.so` أو زيادة حجم الـ APK بملفات JNI مغلقة.
- `.github/workflows/build-apk.yml`:
  - سير عمل GitHub Actions جاهز لبناء ملف `app-debug.apk` تلقائياً عند كل `push` على فرع `main` وتوفيره في تبويب **Actions → Artifacts**.

## تعليمات التشغيل عبر OpenCode
1. فك ضغط الملف وادخل إلى مجلد `ProDocScanner`.
2. أنشئ مستودعاً على GitHub وارفع المشروع إلى فرع `main` باستخدام مفتاح الوصول الشخصي (PAT) عبر متغير البيئة `GITHUB_TOKEN`.
3. راقب تشغيل سير العمل `Build Android Scanner APK` عبر GitHub Actions ثم حمّل ملف `ProDocScanner-Debug-APK`.
