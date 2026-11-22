package com.vkeys.music;

/**
 * Prompt fragments that only 豆包 needs.
 *
 * <p>{@link AiRecommender#buildPrompt} already produces the taste-aware sentence ("我是…请推荐
 * 20 首…"). A web chat has no system message, so the JSON contract that an API call would put
 * there is appended to the same message instead.</p>
 */
final class DoubaoPrompt {
    /** Appended to the user message: the exact shape the scraper parses. */
    static final String OUTPUT_CONTRACT =
            "\n\n要求：\n"
                    + "1. 只回复一个 JSON 对象，不要任何解释、前后缀或 Markdown 代码块；\n"
                    + "2. 格式：{\"songs\":[{\"title\":\"歌名\",\"artist\":\"歌手\","
                    + "\"reason\":\"一句话理由\"}]}；\n"
                    + "3. 一共 20 首真实存在的歌，歌名不要带《》或括号注释；\n"
                    + "4. 不要重复我提到的歌。";

    private DoubaoPrompt() {
    }
}
