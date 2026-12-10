# WebView JS 인터페이스와 자바스크립트 콜백은 이름이 그대로 남아야 한다
-keepclassmembers class com.hsh.mytape.WebBridge {
    @android.webkit.JavascriptInterface <methods>;
}
-keep class com.hsh.mytape.WebBridge { *; }
