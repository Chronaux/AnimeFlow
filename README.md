# AnimeFlow · Android 0.1.0

Нативный Android-клиент для поиска аниме и воспроизведения доступных HLS-потоков.

**Приоритет:** японское аудио (`ja`/`jpn`) и английские субтитры (`en`/`eng`).

## Что входит в исходники

- Каталог AniList: тренды, популярное, поиск, постеры, описание и рейтинги.
- KAA (`kaa.lt`) как отдельный модуль: поиск совпадений, ручной выбор тайтла,
  пагинация серий, получение HLS из JSON-ответов и открытых метаданных видеоплеера.
- Media3 / ExoPlayer: собственный плеер для HLS, WebVTT-дорожки, автоматический приоритет JP/EN,
  возобновление просмотра, стандартные контролы.
- Локальное избранное и сохранение позиции просмотра через SharedPreferences.
- Material 3, тёмная тема, Android 9+ (API 28+).
- GitHub Actions workflow для тестов парсера и сборки **debug APK**.

## Ограничения первой версии

1. Это **исходный проект, а не проверенный APK**. Среда подготовки не имеет Android SDK
   и доступа к Gradle-зависимостям, поэтому сборка и запуск здесь не выполнялись.
2. **Интеграция с KAA основана на опубликованном исходном коде стороннего клиента**,
   а не на подтверждённом запуске этого приложения на телефоне. KAA вправе изменить
   API, видеохостинг, CORS/доступ, заголовки и структуру ответов.
3. `anime.nexus` пока не интегрирован: доступ к сайту ограничен, а воспроизведение
   требует дополнительной сессионной инфраструктуры. **Никаких обходов DRM,
   антибот-защиты и закрытого доступа в проекте нет.**
4. Наличие Japanese Audio и English Soft Sub зависит от конкретного HLS. Если
   сервер не прислал субтитры, приложение их не создаёт.
5. Контролы выбора разрешения/аудиодорожек зависят от возможностей системного
   плеера и конкретного потока. Расширенный выбор дорожек планируется отдельно.
6. Приложение не скачивает контент, не хранит видео и не гарантирует права на его
   распространение. Используйте только законно доступные источники.

## Сборка APK через GitHub (самый простой вариант)

1. Создайте **новый пустой** репозиторий GitHub и загрузите содержимое этого
   каталога в корень репозитория, включая скрытую папку `.github`.
2. Откройте **Actions → Build Android APK → Run workflow**.
3. Дождитесь успешной сборки. В run появится артефакт **AnimeFlow-debug-apk**.
4. Скачайте архив артефакта, внутри `app-debug.apk`. Установите его на Android.

Workflow сначала запускает `:app:testDebugUnitTest`, затем собирает APK.
Workflow использует `gradle` из `gradle/actions/setup-gradle`, поэтому
`gradle-wrapper.jar` не нужен. Для локальной сборки можно использовать установленный
Gradle 8.13 и Android SDK 36: `gradle :app:assembleDebug`.

Если Android Studio предлагает синхронизировать проект через wrapper,
выполните один раз `gradle wrapper --gradle-version 8.13`, чтобы создать wrapper jar/scripts.

## Архитектура

```
app/src/main/java/dev/animeflow/
├── MainActivity.kt
├── data/
│   ├── Models.kt
│   ├── Http.kt
│   ├── AniListRepository.kt
│   ├── KaaPlayerParser.kt
│   ├── KaaSource.kt
│   └── WatchStore.kt
├── ui/
│   ├── AnimeFlowTheme.kt
│   └── App.kt
└── player/
    └── PlayerPage.kt
```

Ключевые API:
- AniList GraphQL `https://graphql.anilist.co` (метаданные)
- KAA `POST https://kaa.lt/api/fsearch`
- KAA `GET https://kaa.lt/api/show/{slug}`
- KAA `GET https://kaa.lt/api/show/{slug}/episodes?ep={n}&lang=ja-JP`
- KAA `GET https://kaa.lt/api/show/{slug}/episode/{episodeSlug}`

Для использования любых источников соблюдайте применимые законы и условия сайтов.

## Основания для KAA-модуля
- https://github.com/aryaniiil/anime-api/blob/main/src/providers/kaa.py
- https://kunai.kitsunekode.in/docs/users/cli-reference
- https://github.com/KitsuneKode/kunai/tree/main/packages/providers/src/kickassanime
