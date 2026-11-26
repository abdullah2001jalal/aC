# نماذج ومكتبات Office Lens (النسخة الأصلية)

نسخة طبق الأصل من الملفات الموجودة في مجلد العمل قبل بناء تطبيق ماسح المستندات. لم تُعدّل الملفات.

## المحتويات

### النماذج (محمولة وقابلة للاستخدام على أي منصة)
| الملف | الحجم | الوصف |
|---|---|---|
| `assets/clf_model.tflite` | 400 KB | مُصنّف TFLite، مُدخل `1×256×256×3` ومُخرج `1×3` |
| `assets/lens/models/mnv2_ep42_wb_quant.ort` | 342 KB | نموذج MobileNetV2 مُكمّم بصيغة ONNX Runtime (ORTM)، مُدخل `1×256×256×3` ومُخرج خريطة حواف `1×256×256×1` |
| `assets/lens/models/triclass_doc_classifier.ort` | 204 KB | مُصنّف ONNX ثلاثي الفئات، مُدخل `1×3×256×256` ومُخرج `1×3` |

### المكتبات الأصلية (أندرويد ARM64 فقط)
مجلد `lib/arm64-v8a/` يحتوي على 31 ملف `.so` مستخرجة من تطبيق Microsoft Office، من أبرزها:
- `libOfficeLens.so` — محرك Office Lens الأصلي (واجهة JNI مغلقة وغير موثّقة).
- `libimage_processing_util_jni.so` — أدوات معالجة الصور.
- `libcsiandroid.so`, `libmsoandroid.so`, `libmso20android.so` … إلخ — مكتبات Office التابعة.

### أخرى
- `DebugProbesKt.bin` — ملفات تصحيح Kotlin.

## ملاحظة
هذه الملفات ثنائية ومأخوذة من تطبيق Microsoft Office؛ المستودع خاص للاستخدام الشخصي/البحثي فقط.
