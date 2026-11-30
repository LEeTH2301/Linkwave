# Linkwave Android

Android 8.0 이상에서 동작하는 첫 시험판입니다. [설치 APK](https://github.com/LEeTH2301/Linkwave/releases/download/android-v0.1.0/Linkwave-Android.apk)를 받은 뒤 파일을 엽니다. 처음 설치할 때 Android가 요청하면 다운로드에 사용한 앱의 **이 출처 허용**을 켭니다. 최신 Android System WebView 또는 Chrome을 사용하세요.

- 유튜브 앱에서 **공유 → Linkwave**를 선택하거나 영상 링크를 붙여 넣으면 현재 목록에 추가됩니다. 공개 재생목록 주소는 전체 곡을 가져옵니다. 곡은 눌러 재생하고 **⋯**에서 이름 변경, 순서 이동, 삭제를 할 수 있습니다.
- **랜덤**과 **반복**은 각각 설정합니다. 영상이 재생되는 동안 **작은 화면**을 누르면 지원 기기에서 PiP로 전환합니다. 유튜브 영상은 인터넷 연결이 필요하며, 게시자가 외부 재생을 허용한 영상만 앱 안에서 재생됩니다.
- **기기 음원**으로 고른 파일은 앱에 저장되어 오프라인에서도 재생할 수 있습니다. **가사**에서 LRCLIB 시간 가사를 검색하거나 LRC·SRT·VTT 파일을 엽니다. 저장한 가사는 같은 곡에서 다시 표시되고, 가사 줄을 누르면 해당 시각으로 이동합니다. 동일 시각에 원어·한국어가 있는 LRC는 함께 표시됩니다.
- 첫 Android판의 가사 검색 출처는 LRCLIB입니다. Windows판의 영상 글자 인식, 음성 분석, ChatGPT 번역 및 유튜브 오디오 캐싱은 이 APK에 포함되지 않습니다. 목록과 가사는 휴대폰의 앱 저장소에 보관합니다.

## 소스 빌드

PowerShell 7, JDK 17, Android SDK Platform 35와 Build Tools 35.0.0이 필요합니다. 저장소 루트에서 실행합니다.

1. JAVA_HOME과 ANDROID_HOME을 설치 경로로 설정합니다.
2. keytool로 개인 서명 키를 만들고 비밀번호를 LINKWAVE_STORE_PASSWORD 환경 변수에 설정합니다. 후속 APK를 같은 앱 위에 설치하려면 같은 키가 필요합니다.
3. 아래 명령을 실행합니다. 결과는 android/build/Linkwave-Android.apk입니다.

~~~powershell
./android/build.ps1 -Keystore /absolute/path/to/your-key.p12 -KeyAlias linkwave
node --test android/tests/library.cjs
~~~
