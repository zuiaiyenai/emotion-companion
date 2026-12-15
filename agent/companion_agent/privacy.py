"""Remove common direct identifiers at the remote model boundary."""
import re

EMAIL = re.compile(r"(?i)(?<![a-z0-9._%+-])[a-z0-9._%+-]+@[a-z0-9.-]+\.[a-z]{2,}")
MOBILE = re.compile(r"(?<!\d)(?:\+?86[ -]?)?1[3-9](?:[ -]?\d){9}(?!\d)")
IDENTITY = re.compile(r"(身份证(?:号码?)?\s*[:：=]?\s*)\d{17}[\dXx](?![0-9Xx])")
CREDENTIAL = re.compile(
    r"(?i)((?:api[_ -]?key|authorization|token|密码|验证码|访问令牌|口令)\s*[:：=]\s*)"
    r"(?:bearer[ \t]+)?[a-z0-9._~+/=-]{4,}"
)


NAMED_IDENTITY = re.compile(
    r"(?i)((?:姓名|联系人|用户名|微信号|QQ号)\s*[:：=]\s*)"
    r"(?:[a-z0-9._-]{2,36}(?:[ \t]+[a-z]{2,20}){0,2}|[\u4e00-\u9fff·]{2,8})"
)
ADDRESS = re.compile(r"((?:详细地址|地址|家庭住址|住址)\s*[:：=]\s*)[^，。；！？,;\r\n]{3,80}")


def for_provider(text: str) -> str:
    text = EMAIL.sub("[邮箱已隐藏]", text)
    text = MOBILE.sub("[手机号已隐藏]", text)
    text = IDENTITY.sub(r"\1[证件号码已隐藏]", text)
    text = NAMED_IDENTITY.sub(r"\1[身份已隐藏]", text)
    text = ADDRESS.sub(r"\1[地址已隐藏]", text)
    return CREDENTIAL.sub(r"\1[凭据已隐藏]", text)
