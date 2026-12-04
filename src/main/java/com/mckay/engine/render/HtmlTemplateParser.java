package com.mckay.engine.render;

import jakarta.inject.Singleton;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;

@Singleton
public class HtmlTemplateParser {
    public Document parse(String html) {
        return Jsoup.parse(html);
    }
}
