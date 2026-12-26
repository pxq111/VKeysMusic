package com.vkeys.music;

/**
 * Prompt fragments that only 豆包 needs.
 *
 * <p>{@link AiRecommender#buildPrompt} already carries the taste snapshot and every quality
 * constraint (count, diversity, real songs, no duplicates). A web chat has no system message, so
 * this tail only adds what a web page needs to be scraped cleanly: answer directly, no web search,
 * no reasoning text, one bare JSON object.</p>
 */
final class DoubaoPrompt {
    /** Appended to the user message: the exact shape the scraper parses. */
    static final String OUTPUT_CONTRACT =
            "\n\n请直接给出最终答案，不要联网搜索，不要输出思考过程或解释。"
                    + "只输出一个 JSON 对象（不要 Markdown 代码块），格式："
                    + "{\"songs\":[{\"title\":\"歌名\",\"artist\":\"歌手\",\"reason\":\"一句话理由\"}]}，"
                    + "共 " + AiRecommender.MAX_RECOMMENDATIONS + " 首。";

    private DoubaoPrompt() {
    }
}