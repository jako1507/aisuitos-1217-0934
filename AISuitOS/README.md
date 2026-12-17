# AI Suit OS (com.aisuit.os)

Kotlin (Jetpack Compose) + C++ (JNI) Android ilovasi. Claude uslubidagi iliq qorong'u interfeys,
suhbat + avtonom agent rejimi, Studio (WebView: HTML/JS/TS/Three.js/Python/SQL/PHP), terminal, fayllar, BYOK.

## APK ni GitHub Actions orqali olish
1. GitHub'da yangi repo oching (masalan `ai-suit-os`).
2. Zip ichidagi BARCHA fayllarni (`.github` papkasi bilan) repoga yuklang (`main` branch).
   - `.github` yashirin papka: tortib tashlab yuklaganda unutmang.
3. `Actions` bo'limida **Build APK** ishga tushadi (yoki `Run workflow` tugmasi).
4. Tugagach, **Artifacts -> app-debug-apk** dan `app-debug.apk` ni yuklab oling va o'rnating.

## Ishlatish
- `Settings` -> provayder tanlang (Groq / OpenRouter / DeepSeek / OpenAI / Gemini / Custom), API kalitni kiriting.
- Skrinshotni ko'rish ("Eyes") uchun vision qo'llaydigan model tanlab, **Vision** ni yoqing.
- `Chat`: oddiy gaplashing yoki "3D kub yasab ber" kabi topshiriq bering. Xato chiqsa AI o'zi 4 martagacha tuzatadi.
- `Terminal`: `help`, `install three`, `python print(2+2)`, `js console.log(1)`, `run index.html`, `ls`, `cat`...
- `Studio`: natija sahnasi; `Video yozish` birinchi `<canvas>` ni Downloads papkasiga saqlaydi.

## Versiyalar
Gradle 8.7, AGP 8.5.0, Kotlin 2.0.0, compileSdk/targetSdk 34, minSdk 26, NDK 26.1.10909125, CMake 3.22.1.
