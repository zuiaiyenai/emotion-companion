import asyncio
from types import SimpleNamespace
from unittest.mock import AsyncMock

import pytest
from langchain_core.exceptions import OutputParserException

from companion_agent.style import AnalysisInput, StyleFeatures, analyze, average_sentence_chars, guidance

FEATURES = {
    "length": "shortReply", "tone": "lively", "humor": "playful", "emotion": "reflective",
    "comfort": "listen", "advice": "onlyAsked", "questions": "rare", "cadence": "brisk",
    "warmth": "warm", "happy": "celebrate", "sad": "giveSpace", "expressions": ["acknowledge"],
}


def test_style_guidance_preserves_current_instructions_and_never_adds_claims():
    features = StyleFeatures(**FEATURES)
    prompt = guidance(features, "happy", "今天别开玩笑，详细说说。")
    assert "本轮不使用玩笑" in prompt
    assert "本轮按用户要求详细解释" in prompt
    assert "不能声称见过对方" in prompt
    assert "给一个共同经历" not in prompt
    assert "至多一个" not in prompt


def test_low_mood_removes_humor_and_uses_support_style():
    prompt = guidance(StyleFeatures(**FEATURES), "sad", "我感觉很低落")
    assert "本轮不使用玩笑" in prompt
    assert "给一点空间" in prompt
    assert "一句温和玩笑" not in prompt


def test_analyze_uses_structured_model_fields_and_locally_counts_sentences():
    features = StyleFeatures(**FEATURES, averageSentenceChars=30)
    ainvoke = AsyncMock(return_value=features)
    chat = SimpleNamespace(with_structured_output=lambda *_args, **_kwargs: SimpleNamespace(ainvoke=ainvoke))
    raw = "[发言人]：今天有点累。明天再聊吧！"
    analysis = asyncio.run(analyze(chat, AnalysisInput(source="txt", text=raw)))
    assert analysis.averageSentenceChars == 5
    assert raw in ainvoke.call_args.args[0][-1].content
    description = asyncio.run(analyze(chat, AnalysisInput(source="description", text="平时简洁一点")))
    assert description.averageSentenceChars is None
    assert average_sentence_chars("。 \n！") is None


def test_malformed_model_output_triggers_one_structural_retry():
    ainvoke = AsyncMock(side_effect=[OutputParserException("invalid sample"), StyleFeatures(**FEATURES)])
    chat = SimpleNamespace(with_structured_output=lambda *_args, **_kwargs: SimpleNamespace(ainvoke=ainvoke))
    assert asyncio.run(analyze(chat, AnalysisInput(source="description", text="短句"))).length == "shortReply"
    assert ainvoke.await_count == 2
    assert "上次输出未满足结构要求" in ainvoke.call_args.args[0][0].content


def test_space_can_be_a_comfort_preference_as_well_as_a_sadness_response():
    features = StyleFeatures(**dict(FEATURES, comfort="giveSpace", sad="soften"))
    assert "安慰时给一点空间" in guidance(features, "sad", "我现在有点难过")


def test_schema_rejects_verbatim_catchphrases_and_persona_fields():
    with pytest.raises(ValueError):
        StyleFeatures(**dict(FEATURES, expressions=["照搬第三方昵称"]))
    with pytest.raises(ValueError):
        StyleFeatures(**dict(FEATURES, persona="某现实人物"))


def test_style_routes_require_token_and_real_model(monkeypatch):
    from fastapi.testclient import TestClient
    monkeypatch.setenv("AGENT_TOKEN", "test-style-token")
    monkeypatch.setenv("AGENT_PROVIDER", "mock")
    from companion_agent.main import create_app
    with TestClient(create_app()) as client:
        url = "/internal/style/analysis"
        body = {"text": "柔和一点", "source": "description"}
        assert client.post(url, json=body).status_code == 401
        headers = {"Authorization": "Bearer test-style-token"}
        assert client.post(url, json=body, headers=headers).status_code == 503
        assert client.post("/internal/style/preview", headers=headers, json={
            "text": "今天有点紧张", "features": FEATURES,
            "companion": {"name": "小树", "tone": "steady", "support": "listen"},
        }).status_code == 503


def test_similar_expression_preferences_do_not_create_a_checklist():
    features = StyleFeatures(**dict(FEATURES, length="detailed", emotion="expressive",
                                     expressions=["mirror", "acknowledge", "summarize"]))
    happy = guidance(features, "happy", "今天我拿了奖")
    sad = guidance(features, "sad", "今天我没拿到奖", "listen")
    assert "具体观察" in happy and "给一点空间" in sad
    assert "具体观察" not in sad
    assert "复述一个重点" not in happy and "简短小结" not in happy
    assert "本轮的需要和伙伴性格" in happy


def test_playfulness_is_optional_and_separate_from_sentence_length():
    playful = guidance(StyleFeatures(**FEATURES), "happy", "今天做成一件事")
    direct = guidance(StyleFeatures(**dict(FEATURES, humor="none")), "happy", "今天做成一件事")
    assert "物件或动作有关的俏皮反差" in playful
    assert "俏皮反差" not in direct
    assert "普通分享用一个短句" in playful and "普通分享用一个短句" in direct


def test_current_listening_request_removes_jokes_advice_and_questions():
    features = StyleFeatures(**dict(FEATURES, questions="frequent"))
    prompt = guidance(features, "happy", "先听我说，不要追问。")
    assert "听用户把话说完" in prompt
    assert "本轮不追问" in prompt and "本轮不使用玩笑" in prompt
    assert "开放问题" not in prompt and "俏皮反差" not in prompt


def test_recent_expression_is_not_repeated_and_partner_tone_wins():
    features = StyleFeatures(**dict(FEATURES, questions="frequent"))
    prompt = guidance(features, "happy", "刚刚把计划做完了。",
                      companion_tone="steady", previous_reply="哈哈，下次还有什么想做的吗？")
    assert "互动自然" not in prompt and "俏皮反差" not in prompt
    assert "开放问题" not in prompt
    assert "具体好事" in prompt


def test_concise_style_leaves_room_for_needed_information_and_turn_override():
    features = StyleFeatures(**FEATURES)
    ordinary = guidance(features, "neutral", "应该怎么和他沟通？", "advice")
    explicit = guidance(features, "neutral", "这次详细说说怎么和他沟通。", "advice")
    assert "保留必要条件和步骤" in ordinary
    assert "本轮按用户要求详细解释" in explicit
    assert "用一个短句" not in explicit


def test_negated_format_request_does_not_enforce_opposite_words_from_the_phrase():
    features = StyleFeatures(**dict(FEATURES, length="detailed"))
    prompt = guidance(features, "neutral", "这次不用详细说说。")
    assert "本轮不额外展开" in prompt
    assert "详细解释" not in prompt and "具体观察" not in prompt
