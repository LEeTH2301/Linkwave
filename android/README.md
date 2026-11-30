# Linkwave Android

Android 8.0 이상에서 동작합니다. [설치 APK](https://github.com/LEeTH2301/Linkwave/releases/download/android-v0.1.2/Linkwave-Android.apk)를 받은 뒤 파일을 엽니다. 기존 시험판 위에 설치하면 저장한 재생목록과 가사를 이어서 씁니다. 처음 설치할 때 Android가 요청하면 다운로드에 사용한 앱의 **이 출처 허용**을 켭니다. 최신 Android System WebView 또는 Chrome을 사용하세요.

- 유튜브 앱에서 **공유 → Linkwave**를 선택하거나 영상 링크를 붙여 넣으면 현재 목록에 추가됩니다. 공개 재생목록 주소는 전체 곡을 가져옵니다. 곡은 눌러 재생하고 **⋯**에서 이름 변경, 순서 이동, 삭제를 할 수 있습니다.
- **랜덤**과 **반복**은 각각 설정합니다. 영상이 재생되는 동안 **작은 화면**을 누르면 지원 기기에서 PiP로 전환합니다. 유튜브 영상은 인터넷 연결이 필요하며, 게시자가 외부 재생을 허용한 영상만 앱 안에서 재생됩니다.
- **기기 음원**으로 고른 파일은 앱에 저장되어 오프라인에서도 재생할 수 있습니다. **가사**를 열면 저장본을 불러오고, 저장본이 없으면 자동으로 검색합니다. **다른 가사 선택**에서 후보를 바꾸거나 LRC·SRT·VTT 파일을 열 수 있습니다. 저장한 가사는 같은 곡에서 다시 표시되고, 가사 줄을 누르면 해당 시각으로 이동합니다. 동일 시각에 원어·한국어가 있는 LRC는 함께 표시됩니다.
- LRCLIB에 지역별 곡명이 없으면 공식 발매 정보의 참여자·길이·발매일로 해외 제목을 대조합니다. YouTube 등록 자막과 영상 ID가 일치하는 VocaDB 가사도 확인합니다. 일반 가사는 텍스트로 표시됩니다. 영상 글자 인식, 음성 분석 및 유튜브 오디오 캐싱은 Windows판에서 사용할 수 있습니다.

## ChatGPT 가사 번역

1. **가사 → ChatGPT 계정 → ChatGPT로 계속하기**를 누릅니다. 열린 브라우저에서 본인 계정으로 로그인하고 Linkwave의 플랜 사용을 승인한 뒤 앱으로 돌아옵니다. API 키 입력은 필요 없습니다. 사용 자격과 한도는 연결할 계정에서 확인할 수 있습니다. [OpenAI 플랜 사용 안내](https://help.openai.com/en/articles/20001542-using-your-chatgpt-plan-in-other-apps-and-sites)
2. 곡에서 시간 가사를 검색하거나 자막 파일을 열고 **한국어로 번역**을 누릅니다. 보낼 줄 수와 첫 줄을 확인하고 본인 계정에서 제공하는 모델을 골라 **번역하기**를 누릅니다.
3. 번역이 완료되면 같은 시각에 원어 아래 한국어가 표시됩니다. 기존 한국어·이중 언어 줄은 그대로 둡니다. 저장된 번역은 오프라인에서도 표시됩니다. **다시 번역하기**를 누르면 현재 가사의 기계 번역만 교체합니다.

휴대폰의 계정 연결 정보는 Android Keystore로 암호화해 저장합니다. **ChatGPT 계정**에서 사용량 확인과 연결 해제를 할 수 있습니다. [ChatGPT 사용량 관리](https://chatgpt.com/settings/usage)

## 소스 빌드

PowerShell 7, JDK 17, Android SDK Platform 35와 Build Tools 35.0.0이 필요합니다. 저장소 루트에서 실행합니다.

1. JAVA_HOME과 ANDROID_HOME을 설치 경로로 설정합니다.
2. keytool로 개인 서명 키를 만들고 비밀번호를 LINKWAVE_STORE_PASSWORD 환경 변수에 설정합니다. 후속 APK를 같은 앱 위에 설치하려면 같은 키가 필요합니다.
3. 아래 명령을 실행합니다. 결과는 android/build/Linkwave-Android.apk입니다.

~~~powershell
./android/build.ps1 -Keystore /absolute/path/to/your-key.p12 -KeyAlias linkwave
node --test android/tests/library.cjs
~~~
