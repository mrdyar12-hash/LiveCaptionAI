# LiveCaption AI — Android + AI backend

نسخة MVP متصلة فعلياً بمحرك تعرف على الكلام وترجمة. التطبيق يلتقط صوت تشغيل الجهاز (Android AudioPlaybackCapture) ويرسل مقاطع WAV قصيرة إلى خادمك؛ الخادم يحول الكلام إلى نص ثم يترجمه ويعيد النص إلى النافذة العائمة.

## ما الذي يعمل في هذا الإصدار؟
- تطبيق Android أصلي Kotlin، Android 10 أو أحدث.
- التقاط صوت الجهاز الداخلي فقط، دون الميكروفون.
- نافذة ترجمة عائمة قابلة للتحريك.
- اختيار لغة الترجمة: العربية والإنجليزية والألمانية والروسية والإسبانية.
- إرسال مقاطع صوتية متتابعة مدتها نحو 4 ثوانٍ إلى الخادم.
- Groq (افتراضي) للتعرف والترجمة، مع OpenAI كخيار احتياطي اختياري إذا عُيّن مفتاحه.
- مفاتيح مزودي الذكاء الاصطناعي تبقى على الخادم ولا تدخل APK.

## حدود مهمة وصريحة
- لا يمكن ضمان التقاط الصوت من كل تطبيق. التطبيق المصدر يجب أن يسمح بالتقاط تشغيله، كما أن بعض المحتوى المحمي DRM يمنع ذلك.
- ليس بثاً صوتياً لحظياً على مستوى كل كلمة: المقاطع تُرسل كل نحو 4 ثوانٍ، ثم تتم عمليتا التعرف والترجمة عبر الإنترنت. التأخير الفعلي يعتمد على الشبكة ومزود AI وقد يكون عدة ثوانٍ أو أكثر.
- الخطة المجانية لدى أي مزود لها حدود استخدام وقد تتغير. عند غياب مفاتيح API أو نفاد الحصة لن تظهر ترجمة.
- Render Free قد يوقف الخادم عند عدم الاستخدام ويحتاج وقت إقلاع عند أول طلب؛ خطة مدفوعة أو استضافة دائمة أفضل للاستجابة المستمرة.
- لم يتم التحقق من تشغيله على جهاز فعلي أو نجاح بناء APK في هذه البيئة. يجب بناءه من GitHub Actions ثم اختباره على هاتفك.

## 1) نشر الخادم على Render
1. ارفع كامل محتويات هذا المشروع إلى مستودع GitHub (المجلدات والملفات، وليس ZIP).
2. أنشئ حساباً في https://render.com وسجّل الدخول عبر GitHub.
3. من Render اختر **New + → Blueprint** ثم اختر مستودع `LiveCaptionAI`.
4. سيقرأ Render ملف `render.yaml` وينشئ خدمة `livecaption-ai-backend`.
5. أنشئ مفتاح Groq من https://console.groq.com/keys وأضفه في Render ضمن Environment باسم `GROQ_API_KEY`.
6. اضغط Deploy وانتظر الحالة Live. انسخ رابط الخدمة مثل `https://livecaption-ai-backend.onrender.com`.
7. افتح `https://YOUR-SERVICE.onrender.com/health` وتأكد أن النتيجة تحتوي `"status":"ok"`.
8. في Render افتح Environment وانسخ قيمة `APP_ACCESS_TOKEN` التي ولّدها Render تلقائياً. لا تنشرها ولا تشاركها.

### استخدام OpenAI كخيار مدفوع احتياطي
أضف `OPENAI_API_KEY` إلى Environment في Render. عندما يفشل Groq، يحاول الخادم OpenAI تلقائياً. يمكن أيضاً تغيير `AI_PROVIDER` إلى `openai` لاستخدام OpenAI مباشرة. هذا يسبب تكاليف حسب أسعار المزود.

## 2) بناء APK عبر GitHub من الهاتف
1. افتح المستودع في GitHub.
2. اضغط **Add file → Upload files** وارفع كل محتويات مجلد المشروع بعد فك ZIP، مع إظهار الملفات المخفية حتى يتم رفع `.github/workflows/android.yml`.
3. اضغط **Commit changes**.
4. افتح تبويب **Actions** ثم workflow باسم **Build Android APK**.
5. اختر **Run workflow** إذا لم يبدأ تلقائياً.
6. بعد نجاح التشغيل افتح صفحة الـ run وانزل إلى **Artifacts** وحمّل `LiveCaptionAI-debug-apk`.
7. فك ZIP الخاص بالـ Artifact وثبّت `app-debug.apk` على هاتف Android.

## 3) إعداد التطبيق
1. افتح LiveCaption AI.
2. اختر لغة الترجمة.
3. أدخل رابط Render الأساسي، بدون `/translate` أو `/health`.
4. أدخل قيمة `APP_ACCESS_TOKEN` في حقل رمز الوصول.
5. اضغط حفظ الإعدادات ثم ابدأ الترجمة.
6. وافق على إذن الظهور فوق التطبيقات، ثم وافق على نافذة التقاط الصوت التي يعرضها Android.
7. افتح YouTube أو Instagram وشغّل فيديو. قد لا تسمح بعض التطبيقات أو المقاطع بالتقاط الصوت.

## إعدادات الخادم
- `AI_PROVIDER`: `groq` (افتراضي) أو `openai`.
- `GROQ_API_KEY`: مطلوب للمزود الافتراضي.
- `OPENAI_API_KEY`: اختياري؛ يستخدم كخيار احتياطي عند تعطل Groq، أو كمزود أساسي عند اختيار `AI_PROVIDER=openai`.
- `APP_ACCESS_TOKEN`: رمز حماية التطبيق. إذا كان مضبوطاً يجب إدخال القيمة نفسها في التطبيق.
- `GROQ_STT_MODEL`: افتراضي `whisper-large-v3-turbo`.
- `GROQ_TRANSLATION_MODEL`: افتراضي `llama-3.3-70b-versatile`.
- `OPENAI_STT_MODEL`: افتراضي `whisper-1`.
- `OPENAI_TRANSLATION_MODEL`: افتراضي `gpt-4o-mini`.

## Endpoint
- `GET /health`
- `POST /translate` multipart fields: `audio` (WAV mono PCM16 16 kHz), `target_language` (`ar`, `en`, `de`, `ru`, `es`); optional header `X-App-Token` when token protection is enabled.

## Local backend run
```bash
cd backend
python -m venv .venv
# activate venv, then:
pip install -r requirements.txt
export GROQ_API_KEY="..."
export APP_ACCESS_TOKEN="..."
uvicorn main:app --host 0.0.0.0 --port 8000
```
