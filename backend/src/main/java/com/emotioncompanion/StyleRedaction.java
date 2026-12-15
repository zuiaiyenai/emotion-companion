package com.emotioncompanion;

import java.util.regex.Pattern;

final class StyleRedaction {
    private static final Pattern URL = Pattern.compile("(?i)(?:https?://|www\\.)[^\\s，。；！？]+");
    private static final Pattern EMAIL = Pattern.compile("(?i)[\\w.+%-]+@[\\w.-]+\\.[a-z]{2,}");
    private static final Pattern CODE = Pattern.compile("(?:验证码|提取码|口令)\\s*[:：是]?\\s*[A-Za-z0-9]{4,12}");
    private static final Pattern NUMBER = Pattern.compile("(?<![0-9])[0-9](?:[ -]?[0-9]){6,}[Xx]?(?![0-9])");
    private static final Pattern IDENTITY = Pattern.compile(
            "(?i)(?:微信号|QQ号|账号|用户名|昵称)\\s*[:：是为]?\\s*[a-z0-9_\\-\\p{IsHan}]{3,24}|@[a-z0-9_\\-\\p{IsHan}]{2,24}");
    private static final Pattern PERSON = Pattern.compile(
            "(?:我叫|他叫|她叫|姓名是|姓名[:：]|联系人[:：是]|我的名字是|真名是)\\s*[\\p{IsHan}·]{2,5}|"
            + "(?:我叫|他叫|她叫|姓名[:：]|联系人[:：是]|我的名字是)\\s*[a-zA-Z]+(?: +[a-zA-Z]+){0,2}");
    private static final Pattern ADDRESS = Pattern.compile(
            "(?:详细地址|家庭住址|地址[:：]|住址[:：]|我住在)[^\\r\\n，。；！？]{3,80}|"
            + "[\\p{IsHan}0-9]{2,24}(?:路|街|巷)\\s*[0-9]{1,6}\\s*号(?:[\\p{IsHan}0-9]{0,10}(?:幢|栋|室))?");
    private static final Pattern SPEAKER = Pattern.compile(
            "(?m)^[\\t ]*(?:\\[[^\\]\\r\\n]{1,24}\\][\\t ]*)?[^\\r\\n:：\\s\\[\\]，。！？]{1,20}[:：][\\t ]*");

    private StyleRedaction() {}

    static String redact(String original) {
        String text = URL.matcher(original.strip()).replaceAll("[链接已隐藏]");
        text = EMAIL.matcher(text).replaceAll("[邮箱已隐藏]");
        text = CODE.matcher(text).replaceAll("[验证码已隐藏]");
        text = NUMBER.matcher(text).replaceAll("[号码已隐藏]");
        text = IDENTITY.matcher(text).replaceAll("[帐号已隐藏]");
        text = PERSON.matcher(text).replaceAll("[姓名已隐藏]");
        text = ADDRESS.matcher(text).replaceAll("[地址已隐藏]");
        return SPEAKER.matcher(text).replaceAll("[发言人]：");
    }
}
