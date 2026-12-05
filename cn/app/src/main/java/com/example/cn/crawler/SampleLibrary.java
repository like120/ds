package com.example.cn.crawler;

/**
 * Starter graphs shipped with the studio. They are real, runnable pipelines aimed at
 * public, low-friction pages so the recorder can be experienced without any setup.
 */
public final class SampleLibrary {

    private SampleLibrary() {
    }

    public static Graph blank() {
        Graph g = new Graph();
        g.name = "untitled pipeline";
        g.startUrl = "https://news.ycombinator.com/";
        GraphNode nav = g.add(GraphNode.T_NAVIGATE);
        nav.url = g.startUrl;
        nav.label = "打开首页";
        GraphNode select = g.add(GraphNode.T_SELECT);
        select.selector = "tr.athing .titleline > a";
        select.label = "标题列";
        GraphNode extract = g.add(GraphNode.T_EXTRACT);
        extract.selector = "tr.athing";
        extract.template = "{{title}}|{{href}}";
        extract.extra.put("field", "stories");
        extract.label = "标题和链接";
        g.relink();
        return g;
    }

    public static Graph quotesToScrape() {
        Graph g = new Graph();
        g.name = "名言 · 自动翻页";
        g.startUrl = "https://quotes.toscrape.com/";
        GraphNode nav = g.add(GraphNode.T_NAVIGATE);
        nav.url = g.startUrl;
        nav.label = "打开名言页";

        GraphNode wait = g.add(GraphNode.T_WAIT);
        wait.waitMs = 600;

        GraphNode sel = g.add(GraphNode.T_SELECT);
        sel.selector = "div.quote";
        sel.label = "名言卡片";
        sel.maxItems = 20;

        GraphNode text = g.add(GraphNode.T_EXTRACT);
        text.selector = "div.quote";
        text.template = "{{.text}}";
        text.extra.put("field", "quote");
        text.label = "名言正文";

        GraphNode author = g.add(GraphNode.T_EXTRACT);
        author.selector = "div.quote";
        author.template = "{{.author}}";
        author.extra.put("field", "author");
        author.label = "author";

        GraphNode tag = g.add(GraphNode.T_EXTRACT);
        tag.selector = "div.quote";
        tag.template = "{{.tags}}";
        tag.extra.put("field", "tags");
        tag.label = "tags";

        GraphNode pager = g.add(GraphNode.T_PAGINATE);
        pager.selector = "li.next a";
        pager.extra.put("next", "li.next a");
        pager.extra.put("maxPages", "3");
        pager.label = "下一页";

        nav.url = g.startUrl;
        g.relink();
        return g;
    }

    public static Graph hackerNews() {
        Graph g = new Graph();
        g.name = "HN · 热帖榜";
        g.startUrl = "https://news.ycombinator.com/";
        GraphNode nav = g.add(GraphNode.T_NAVIGATE);
        nav.url = g.startUrl;
        nav.label = "打开 HN";

        GraphNode rows = g.add(GraphNode.T_SELECT);
        rows.selector = "tr.athing";
        rows.label = "帖子列表";
        rows.maxItems = 30;

        GraphNode title = g.add(GraphNode.T_EXTRACT);
        title.selector = "tr.athing .titleline > a";
        title.template = "{{text}}";
        title.extra.put("field", "title");
        title.label = "title";

        GraphNode href = g.add(GraphNode.T_ATTR);
        href.selector = "tr.athing .titleline > a";
        href.extra.put("attr", "href");
        href.extra.put("field", "url");
        href.label = "帖子链接";

        GraphNode rank = g.add(GraphNode.T_EXTRACT);
        rank.selector = "tr.athing .rank";
        rank.template = "{{text}}";
        rank.extra.put("field", "rank");
        rank.label = "rank";

        GraphNode score = g.add(GraphNode.T_EXTRACT);
        score.selector = "td.subtext .score";
        score.template = "{{text}}";
        score.extra.put("field", "score");
        score.label = "score";

        GraphNode pager = g.add(GraphNode.T_PAGINATE);
        pager.selector = "a.morelink";
        pager.extra.put("next", "a.morelink");
        pager.extra.put("maxPages", "2");
        pager.label = "more";

        GraphNode js = g.add(GraphNode.T_SCRIPT);
        js.extra.put("script", "JSON.stringify({title: document.title, links: document.links.length})");
        js.extra.put("field", "page_meta");
        js.label = "页面信息";
        g.relink();
        return g;
    }

    public static Graph wikiTable() {
        Graph g = new Graph();
        g.name = "维基 · 抓表格";
        g.startUrl = "https://en.wikipedia.org/wiki/List_of_countries_by_population_(United_Nations)";
        GraphNode nav = g.add(GraphNode.T_NAVIGATE);
        nav.url = g.startUrl;
        nav.label = "打开维基页";

        GraphNode wait = g.add(GraphNode.T_WAIT);
        wait.waitMs = 1000;

        GraphNode sel = g.add(GraphNode.T_SELECT);
        sel.selector = "table.wikitable tbody tr";
        sel.label = "表格行";
        sel.maxItems = 40;

        GraphNode country = g.add(GraphNode.T_EXTRACT);
        country.selector = "table.wikitable tbody tr";
        country.template = "{{td[0]}}";
        country.extra.put("field", "country");
        country.label = "country";

        GraphNode pop = g.add(GraphNode.T_EXTRACT);
        pop.selector = "table.wikitable tbody tr";
        pop.template = "{{td[1]}}";
        pop.extra.put("field", "population");
        pop.label = "population";

        GraphNode scroll = g.add(GraphNode.T_SCROLL);
        scroll.extra.put("passes", "3");
        scroll.label = "滑动加载";
        g.relink();
        return g;
    }

    public static Graph booksToScrape() {
        Graph g = new Graph();
        g.name = "书城 · 逐本进详情";
        g.startUrl = "https://books.toscrape.com/";
        GraphNode nav = g.add(GraphNode.T_NAVIGATE);
        nav.url = g.startUrl;
        nav.label = "打开书城";

        GraphNode cards = g.add(GraphNode.T_SELECT);
        cards.selector = "article.product_pod";
        cards.label = "书本卡片";
        cards.maxItems = 12;

        GraphNode title = g.add(GraphNode.T_EXTRACT);
        title.selector = "article.product_pod h3 a";
        title.template = "{{title}}";
        title.extra.put("field", "title");
        title.label = "title";

        GraphNode price = g.add(GraphNode.T_EXTRACT);
        price.selector = "article.product_pod .price_color";
        price.template = "{{text}}";
        price.extra.put("field", "price");
        price.label = "price";

        GraphNode link = g.add(GraphNode.T_ATTR);
        link.selector = "article.product_pod h3 a";
        link.extra.put("attr", "href");
        link.extra.put("field", "detail_url");
        link.label = "详情链接";

        GraphNode detail = g.add(GraphNode.T_DETAIL);
        detail.extra.put("column", "detail_url");
        detail.selector = "div#product_description + p";
        detail.extra.put("field", "blurb");
        detail.label = "抓简介";
        g.relink();
        return g;
    }
}
