<p align="center">
  <img src="./.github/readme-images/app-icon.png" width="160" alt="ShinKu Logo">
</p>

<h1 align="center">ShinKu</h1>

<p align="center">
  <strong>ShinKu</strong> (Crimson) is a modern, rebranded, and enhanced fork of the SY base, which itself is a feature-rich fork of <a href="https://github.com/mihonapp/mihon">Mihon</a> (formerly Tachiyomi).
</p>

<p align="center">
  ShinKu aims to provide a more immersive and intelligent manga-reading experience by combining the unique features of SY with advanced AI-powered discovery and a modernized UI.
</p>

> **中文版 Fork 说明**
>
> 本仓库是 [wyyqdg/ShinKu](https://github.com/wyyqdg/ShinKu)，基于上游 [Harrys-HQ/ShinKu](https://github.com/Harrys-HQ/ShinKu) 修改，主要提供完整的**简体中文**界面与本地化体验。
>
> 上游本身支持多语言，本 Fork 保留完整的多语言架构，**并非只保留中文**；你仍然可以在应用内切换其他语言。
>
> This is a Simplified Chinese-localized fork of [Harrys-HQ/ShinKu](https://github.com/Harrys-HQ/ShinKu). Upstream multi-language support is preserved.

---

## 🀄 本 Fork 的本地化与增强

*   **完整简体中文：** 补全应用本体、ShinKu 设置以及 AI/翻译相关的中文文案，并覆盖大量此前硬编码的英文弹窗、提示与操作项；其他语言保持可用。
*   **AI 与翻译增强：** 翻译目标语言包含中文；支持云端翻译同意开关、上下文翻译开关、自动/手动预翻译下一章；支持多个独立的自定义 OpenAI 兼容供应商，可分别保存地址、密钥和模型、调整顺序并获取模型列表。
*   **实时翻译修复：** 改进阅读器 OCR 对长图、分块、缩放及源语言识别的处理，并修复缓存串页、识别不到文字等问题。
*   **扩展与构建兼容：** 支持 `index.pb` 格式的扩展仓库（如 Keiyoushi），保持 `eu.kanade.tachiyomi` 扩展 ABI 兼容，并移除未使用的 Firebase 依赖。

---

## 📱 App Highlights

<p align="center">
  <img src="./.github/readme-images/screenshot-library.jpg" width="48%" alt="Sanctuary Library" />
  &nbsp;
  <img src="./.github/readme-images/screenshot-discover.jpg" width="48%" alt="Modern Discover Feed" />
</p>
<p align="center">
  <em>Sanctuary Library with Jump-Back Deck & Floating Glass Dock (Left) • Modern Discover Feed with Hero Carousel & Genre Cloud (Right)</em>
</p>

<br>

<p align="center">
  <img src="./.github/readme-images/screenshot-journey-overview.jpg" width="31%" alt="Reading Journey Overview" />
  &nbsp;
  <img src="./.github/readme-images/screenshot-journey-velocity.jpg" width="31%" alt="Reading Velocity & Genres" />
  &nbsp;
  <img src="./.github/readme-images/screenshot-journey-milestones.jpg" width="31%" alt="Reader Milestones" />
</p>
<p align="center">
  <em>Reading Journey: Overview & Streaks (Left) • Velocity & Top Genres (Center) • Milestones & Badges (Right)</em>
</p>

---

## ✨ Unique ShinKu Features

In addition to all features from TachiyomiSY and Mihon, ShinKu introduces:

*   **Modern Discover Feed:** Reimagined browsing hub with a dynamic Featured Hero Carousel, interactive Genre Cloud, personalized "Titles For You", and instant 0ms preloading.
*   **Floating Glass Navigation Dock:** Dynamic island squircle dock with true edge-to-edge transparent backing and optional auto-hide on scroll for complete reading immersion.
*   **Sanctuary Jump-Back Deck:** Continue reading carousel at the top of your library that automatically collapses on scroll while keeping category tabs pinned and intact.
*   **Vibe Search & "For You" (AI Discovery):** Search for manga using natural language or receive personalized recommendations based on your library activity, powered by Google Gemini AI.
*   **Interactive Area OCR & In-Place Translation (BETA):** Long-press any page to freeze a 1:1 screen snapshot and crop custom speech balloons, background signs, or sound effects for instant in-place scanlation translation.
*   **Whole-Chapter Batch Translation:** On-demand background translation of entire chapters with persistent disk caching, non-maximum suppression (NMS) bubble deduplication, and an unobtrusive progress pill.
*   **Universal Tracker Read Progress Sync:** Automatically synchronizes chapter read status bidirectionally from external trackers (AniList, MyAnimeList, Kitsu, Shikimori, Bangumi, Kavita, Suwayomi, Comick) to your local library.
*   **AI Live Translation Engine:** On-the-fly multi-language page translation supporting Google Gemini Cloud API, OpenAI-compatible endpoints (OpenRouter, DeepSeek, Groq), on-device AICore / Gemini Nano, and offline Google ML Kit.
*   **Reading Journey Card:** A beautiful, interactive statistics card at the top of your "More" tab tracking your total chapters read, time patterns, and genre heatmaps.
*   **Immersive Atmosphere:** Experience manga with **Atmospheric Audio** (genre-matching ambient sounds) and **Mood Lighting** (color temperature adjustments matching the manga's vibe).
*   **Dynamic UI & Depth:** An immersive UI where colors shift dynamically to match the manga cover, now enhanced with **Backdrop Blurs** in the Library and Info screens.
*   **Tactile Haptics:** Subtle haptic feedback for page turns, milestone achievements, and library interactions.
*   **Smart Categorizer:** Automatically organize your library into clean, one-word categories: *Library, Reading, Queue, Finished, and Dropped*.
*   **Dead Source Scanner:** Specialized tool to find and quickly migrate manga from uninstalled extensions.
*   **Failed Updates Migration:** A dedicated menu to easily handle and migrate manga that failed to refresh in your last library update.
*   **Library Update Speed Toggle:** Control your update concurrency with three specialized modes: Standard, Boost, and Extreme.

---

## 🚀 Retained Core Features

ShinKu preserves and enhances the best features from TachiyomiSY and Mihon:

*   **Feed Menu:** Pin your favorite searches, popular, and latest updates to a single view (replaces the old Latest tab).
*   **Manga Recommendations:** Discover new series based on what you are currently reading via community and source recommendations.
*   **Advanced Filtering:** Lewd filters, tracking filters, and custom source categories to keep your library organized.
*   **Metadata Editing:** Edit manga info, tags, and covers directly within the app, and merge multiple versions of the same manga.
*   **Mihon Foundation:** Online/Offline reading, massive source library via extensions, configurable reader, multi-tracker support, and local/cloud backups.

---

## 👥 ShinKu Contributors

Direct maintainers and code contributors to the ShinKu project:

| Contributor | Role & Contributions |
| :--- | :--- |
| <a href="https://github.com/Harrys-HQ"><img src="https://github.com/Harrys-HQ.png?size=40" width="24" valign="middle" alt="Harrys-HQ" /> **Harrys-HQ**</a> | Lead Maintainer & Core Developer (Sanctuary UI, AI Discovery, Area OCR & Live Translation, MangaBaka Tracker, Release Pipeline) |
| <a href="https://github.com/Alex17273747576777"><img src="https://github.com/Alex17273747576777.png?size=40" width="24" valign="middle" alt="Alex17273747576777" /> **Alex17273747576777**</a> | Code Contributor — Persisted library merge groups ([#34](https://github.com/Harrys-HQ/ShinKu/pull/34)), domain-level 25-source feed cap ([#36](https://github.com/Harrys-HQ/ShinKu/pull/36)), and feed cap i18n tokenization ([#37](https://github.com/Harrys-HQ/ShinKu/pull/37)) |

---

## 📜 Credits & Attributions

ShinKu is built upon the incredible work of the following projects and developers:

*   **[Mihon](https://github.com/mihonapp/mihon) / [Tachiyomi](https://github.com/tachiyomiorg/tachiyomi):** The core foundation of modern open-source manga reading on Android.
*   **[TachiyomiSY](https://github.com/jobobby04/TachiyomiSY):** The primary base for ShinKu, providing advanced library management and E-Hentai/ExHentai support.
*   **[TachiyomiJ2K](https://github.com/arun0009/TachiyomiJ2K):** Inspiration for the dynamic UI elements and immersive layouts.
*   **[Neko](https://github.com/nekomanga/Neko):** Inspiration for the semantic/recommendation discovery concepts.
*   **[Google Gemini](https://aistudio.google.com/):** Powering the AI Vibe Search features.

---

## 🛠 Setup & Installation

1.  **Download:** Grab the latest `ShinKu-*.apk` from this fork's [Releases](https://github.com/wyyqdg/ShinKu/releases/latest). You can also track and update ShinKu automatically via [Obtainium](https://github.com/ImranR98/Obtainium) using this repository URL.
2.  **API Setup:** To enable **Vibe Search** or AI translation, get an API key from [Google AI Studio](https://aistudio.google.com/app/apikey) or another supported provider and enter it in **Settings > ShinKu Settings > ShinKu AI & Engines** (中文界面：**设置 > ShinKu 设置 > ShinKu AI 与引擎**).
3.  **Performance:** Enable **120Hz support** or the **E-Ink profile** in **Settings > ShinKu Settings > Performance mode**.
4.  **Migration:** Coming from Mihon or SY? Backups are fully compatible! Just restore your `.tachibk` file in **Settings > Data and storage**.

---

*ShinKu is not affiliated with Google or any of the manga sources provided by its extensions. It is a tool for personal library management.*
