# 폰브리지 (PhoneBridge)

에이전트(피클 등)가 **ADB·PC·루팅 없이, 네트워크로 안드로이드 폰을 보고 조작**하게 해주는 앱입니다.

앱을 설치하고 **시작**만 누르면, 폰이 직접 ADB 브리지와 **같은 제어 API**(`/api/info`,
`/api/screen.png`, `/api/ui`, `/api/tap` …)를 띄웁니다 — 폰 안의 공식 API인
**접근성 서비스**(탭·스와이프·텍스트)와 **MediaProjection**(화면 캡처)으로요. 에이전트는
관제 허브를 통해 접근합니다.

> [AdCloser](https://github.com/JaekunE2/adcloser)의 짝: AdCloser는 광고를 폰에서 스스로
> 닫고, 폰브리지는 고정 규칙으로 안 되는 어렵거나 일회성 작업을 에이전트가 직접 처리하게 합니다.

## 왜 ADB가 없나

무선 ADB(`adb connect …:5555`)는 adb 서버가 재시작되거나 폰이 재부팅되면 **인증이 풀려**
매번 폰에서 "USB 디버깅 허용"을 다시 눌러야 하고, 돌릴 PC/호스트도 필요합니다. 폰브리지는
폰 안의 API만 쓰므로 **재승인 프롬프트도, 띄워둘 호스트도 없습니다.** 접근성 1회만 켜면 끝.

## 할 수 있는 것

| 엔드포인트 | 동작 | 기반 |
|---|---|---|
| `GET /api/info` | 화면 크기·현재 앱 | 접근성 |
| `GET /api/ui` | 요소 목록 `[{i,text,desc,id,clickable,editable,x,y}]` | 접근성 |
| `GET /api/screen.png` | 스크린샷 | MediaProjection |
| `POST /api/tap` | `{x,y}` \| `{i}` \| `{text}` | 제스처 |
| `POST /api/swipe` | `{dir}` \| `{x1,y1,x2,y2,ms}` | 제스처 |
| `POST /api/longpress` | `{x,y,ms}` | 제스처 |
| `POST /api/text` | 포커스된 입력칸에 `{text}` (한글 OK, 별도 키보드 불필요) | `ACTION_SET_TEXT` |
| `POST /api/key` | `{key: back\|home\|recents\|notifications\|enter}` | 글로벌 액션 |
| `GET /api/apps` · `POST /api/launch` | 앱 목록 / 실행 | PackageManager |
| `POST /api/open` | `{url}` 링크·딥링크 열기 | Intent |
| `GET /api/health` | 생존 확인 (토큰 불필요) | — |

`/api/health`를 뺀 모든 `/api/*` 호출은 앱에 표시된 토큰이 필요합니다
(`X-Agent-Token: <토큰>` 헤더 또는 `?token=<토큰>`).

## 설정

1. APK 설치 후 **폰브리지** 실행.
2. **① 접근성 켜기** — 접근성 설정이 열리면 폰브리지를 켭니다.
3. **② 화면 공유 + 세션 시작** — 안드로이드가 화면 캡처 허용을 묻습니다(녹화/미러링 동의와 동일).
   세션 중에는 상시 알림이 표시됩니다. (스크린샷이 필요 없으면 *제어만 시작*.)
4. 앱에 `http://<폰IP>:18080` 주소와 토큰이 표시됩니다. 이 주소+토큰을 관제 허브에
   안드로이드 기기로 등록하면, 허브가 같은 API를 에이전트에 중계합니다.

## 프라이버시·안전

- 제어는 **세션이 켜진 동안에만** 동작하고, 앱/알림에서 언제든 중지할 수 있습니다.
- 화면 공유는 명시적·세션별이며, 그동안 OS 캐스트 아이콘이 계속 표시됩니다.
- 은행·`FLAG_SECURE` 화면은 OS가 캡처에서 자동으로 검게 처리합니다.
- 토큰이 모든 제어 트래픽을 막고, 재발급할 수 있습니다.
- 이 앱은 **자체 서버로 통신하지 않습니다** — 지정한 허브만 로컬로 수신합니다. 분석·하드코딩 주소 없음.

## 빌드

```
gradle :app:assembleDebug      # app/build/outputs/apk/debug/app-debug.apk
```
JDK 17+, Android SDK 34, minSdk 24, AndroidX 미사용. 서명 릴리스는 저장소 루트에
`keystore.properties`(git 제외)를 두면 됩니다.

## 상태

초기(v0.1): 제어 API(접근성) + 온디맨드 스크린샷(MediaProjection)을 로컬 HTTP 서버로 제공,
토큰 게이트, LAN의 관제 허브 경유. 다음: 인바운드 포트 없이 LAN 밖(셀룰러/NAT)에서도 되도록
아웃바운드 WebSocket 릴레이.

MIT 라이선스.
