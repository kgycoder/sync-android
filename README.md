# SYNC Android

SYNC 음악 앱의 Android 버전입니다. 기존 Windows Forms 앱의 WebView UI를 Android WebView로 포팅했습니다.

## 아키텍처

```
Android App
├── MainActivity.java        — WebView 호스트 + JS ↔ Java 브리지
├── SyncBackendService.java  — YouTube 검색 / 가사 fetch / 미디어 세션 / 알림
├── MediaActionReceiver.java — 알림 버튼 (이전/재생일시정지/다음) 처리
└── assets/
    ├── index.html           — 기존 UI (Android용 패치 적용)
    ├── app.js               — 기존 앱 로직 (Android 브리지 패치 적용)
    ├── style.css            — 기존 스타일
    ├── android.css          — Android 전용 CSS 오버라이드
    └── android_bridge.js    — window.chrome.webview → AndroidBridge 폴리필
```

## GitHub Actions로 APK 빌드하기

### 1. 이 저장소를 GitHub에 Push

```bash
git init
git add .
git commit -m "Initial commit"
git remote add origin https://github.com/<username>/sync-android.git
git push -u origin main
```

### 2. Actions 탭에서 빌드 확인

- Push 하면 자동으로 `.github/workflows/build.yml` 이 실행됩니다
- **Actions** 탭 → 최신 워크플로우 클릭 → **Artifacts** 섹션에서 APK 다운로드

### 3. 수동 빌드 트리거

GitHub 저장소 → **Actions** → **Build SYNC APK** → **Run workflow**

### 4. 릴리즈 APK 생성 (태그 Push)

```bash
git tag v1.0.0
git push origin v1.0.0
```
→ GitHub Release가 자동 생성되고 APK가 첨부됩니다.

## 로컬 빌드 (선택 사항)

Android Studio 또는 커맨드라인:
```bash
./gradlew assembleDebug
# APK 위치: app/build/outputs/apk/debug/app-debug.apk
```

## 기존 Windows 앱과의 차이점

| 기능 | Windows | Android |
|------|---------|---------|
| 사이드바 | 좌측 세로 네비게이션 | 하단 탭 바 |
| 타이틀바 | Windows 창 컨트롤 | 숨김 (Android 상태바) |
| 오버레이 모드 | 지원 | **미지원** (Android 없음) |
| 미디어 알림 | Windows 시스템 트레이 | Android 미디어 알림 (이전/재생/다음) |
| 브리지 | `window.chrome.webview` | `window.AndroidBridge` |

## 필요 사항

- Android 8.0 (API 26) 이상
- 인터넷 연결 (YouTube, lrclib.net, music.163.com)
