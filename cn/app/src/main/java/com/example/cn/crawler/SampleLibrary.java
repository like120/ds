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
        nav.label = "open front page";
        GraphNode select = g.add(GraphNode.T_SELECT);
        select.selector = "tr.athing .titleline > a";
        select.label = "story titles";
        GraphNode extract = g.add(GraphNode.T_EXTRACT);
        extract.selector = "tr.athing";
        extract.template = "{{title}}|{{href}}";
        extract.extra.put("field", "stories");
        extract.label = "title + link";
        g.relink();
        return g;
    }

    public static Graph quotesToScrape() {
        Graph g = new Graph();
        g.name = "quotes · paginated";
        g.startUrl = "https://quotes.toscrape.com/";
        GraphNode nav = g.add(GraphNode.T_NAVIGATE);
        nav.url = g.startUrl;
        nav.label = "open quotes";

        GraphNode wait = g.add(GraphNode.T_WAIT);
        wait.waitMs = 600;

        GraphNode sel = g.add(GraphNode.T_SELECT);
        sel.selector = "div.quote";
        sel.label = "quote cards";
        sel.maxItems = 20;

        GraphNode text = g.add(GraphNode.T_EXTRACT);
        text.selector = "div.quote";
        text.template = "{{.text}}";
        text.extra.put("field", "quote");
        text.label = "quote text";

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
        pager.label = "next page";

        nav.url = g.startUrl;
        g.relink();
        return g;
    }

    public static Graph hackerNews() {
        Graph g = new Graph();
        g.name = "hn · top stories";
        g.startUrl = "https://news.ycombinator.com/";
        GraphNode nav = g.add(GraphNode.T_NAVIGATE);
        nav.url = g.startUrl;
        nav.label = "open hn";

        GraphNode rows = g.add(GraphNode.T_SELECT);
        rows.selector = "tr.athing";
        rows.label = "story rows";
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
        href.label = "story url";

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
        js.label = "page meta";
        g.relink();
        return g;
    }

    public static Graph wikiTable() {
        Graph g = new Graph();
        g.name = "wiki · table scrape";
        g.startUrl = "https://en.wikipedia.org/wiki/List_of_countries_by_population_(United_Nations)";
        GraphNode nav = g.add(GraphNode.T_NAVIGATE);
        nav.url = g.startUrl;
        nav.label = "open wiki";

        GraphNode wait = g.add(GraphNode.T_WAIT);
        wait.waitMs = 1000;

        GraphNode sel = g.add(GraphNode.T_SELECT);
        sel.selector = "table.wikitable tbody tr";
        sel.label = "table rows";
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
        scroll.label = "lazy load";
        g.relink();
        return g;
    }

    public static Graph booksToScrape() {
        Graph g = new Graph();
        g.name = "books · detail drill";
        g.startUrl = "https://books.toscrape.com/";
        GraphNode nav = g.add(GraphNode.T_NAVIGATE);
        nav.url = g.startUrl;
        nav.label = "open catalogue";

        GraphNode cards = g.add(GraphNode.T_SELECT);
        cards.selector = "article.product_pod";
        cards.label = "product cards";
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
        link.label = "detail url";

        GraphNode detail = g.add(GraphNode.T_DETAIL);
        detail.extra.put("column", "detail_url");
        detail.selector = "div#product_description + p";
        detail.extra.put("field", "blurb");
        detail.label = "drill description";
        g.relink();
        return g;
    }
}
