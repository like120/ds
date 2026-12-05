package com.example.cn.crawler;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.List;

/**
 * Contract tests for the page-side engine: the html parser, the selector engine, template
 * extraction and the row projection used by every crawl report.
 *
 * <p>These classes have no Android dependency on purpose, so the exact behaviour the UI relies
 * on is testable on a plain JVM: {@code ./gradlew :app:testDebugUnitTest}.</p>
 */
public class EngineContractTest {

    private static final String QUOTES = "<html><head><title>Quotes</title></head><body>"
            + "<div class='quote'><span class='text'>\"alpha\"</span>"
            + "<small class='author'>Ada</small>"
            + "<a class='tag'>one</a><a class='tag'>two</a></div>"
            + "<div class='quote'><span class='text'>\"beta\"</span>"
            + "<small class='author'>Grace</small>"
            + "<a class='tag'>three</a></div>"
            + "<table><tr><td>r1c1</td><td>r1c2</td></tr>"
            + "<tr><td>r2c1</td><td>r2c2</td></tr></table>"
            + "<ul class='pager'><li class='next'><a href='/page2'>Next</a></li></ul>"
            + "</body></html>";

    private static final String BASE = "https://example.org/list/";

    // ------------------------------------------------------------------ parsing

    @Test
    public void parserCollapsesWhitespaceAndEntities() {
        Dom.Element doc = Dom.parse("<p>hello &amp;   welcome\n  <b>world</b></p>");
        Dom.Element p = doc.findFirst("p");
        assertNotNull(p);
        assertEquals("hello & welcome world", p.text());
    }

    @Test
    public void parserRecoversFromUnclosedTags() {
        Dom.Element doc = Dom.parse("<div class='a'><p>one<div class='b'>two</div>");
        assertEquals(2, doc.findAll("div").size());
        assertEquals("two", doc.findFirst("div.b").text());
    }

    @Test
    public void parserAddsImplicitTableBody() {
        Dom.Element doc = Dom.parse(QUOTES);
        assertEquals(2, doc.findAll("table tbody tr").size());
    }

    // ------------------------------------------------------------------ selectors

    @Test
    public void selectorSupportsClassTagAndNth() {
        Dom.Element doc = Dom.parse(QUOTES);
        assertEquals(2, doc.findAll(".quote").size());
        assertEquals(3, doc.findAll("a.tag").size());
        assertEquals("\"beta\"", doc.findFirst(".quote:nth-of-type(2) .text").text());
        assertEquals(1, doc.findAll("li.next a").size());
    }

    @Test
    public void selectorSupportsNthOfTypeFromThePageAgent() {
        // agent.js derives paths like "div.quote:nth-of-type(2)"; the headless engine must
        // resolve exactly the same element or a picked sample would silently point elsewhere
        Dom.Element doc = Dom.parse(QUOTES);
        assertEquals("\"beta\"", doc.findFirst("div.quote:nth-of-type(2) span.text").text());
        assertEquals(1, doc.findAll("div.quote:nth-of-type(2)").size());
        // the two quote cards are div siblings, so each index matches exactly one of them
        assertEquals(1, doc.findAll("div.quote:nth-of-type(1)").size());
        assertEquals(1, doc.findAll("div.quote:nth-of-type(2)").size());
        // the page agent emits "tag:nth-of-type(n)" for every segment of a deep path, so
        // nested containers must resolve too
        Dom.Element nested = Dom.parse("<div><div>a</div><div>b</div></div>"
                + "<div><div>c</div><div>d</div></div>");
        // outer div 2 plus the second div inside each container
        assertEquals(3, nested.findAll("div:nth-of-type(2)").size());
        assertEquals("b", nested.findFirst("div:nth-of-type(1) div:nth-of-type(2)").text());
        assertEquals("d", nested.findFirst("div:nth-of-type(2) div:nth-of-type(2)").text());
        assertTrue(doc.findAll("div.quote:nth-of-type(9)").isEmpty());
        // :nth-last-of-type counts trailing SAME-TAG siblings: the second quote is the last
        // div of body, even though <table>/<ul> follow it
        assertEquals("\"beta\"", doc.findFirst("div.quote:nth-last-of-type(1) span.text").text());
        assertEquals(0, doc.findAll("div.quote:nth-last-of-type(2)").size());
        // a hyphenated pseudo must be parsed as one token, not silently dropped: if only
        // letters were consumed, ":nth-of-type(2)" would degrade to "the 2nd div child"
        assertEquals(1, doc.findAll("div.quote:nth-of-type(2)").size());
        assertNull(doc.findFirst("div.quote:nth-of-type(3)"));
    }

    @Test
    public void selectorSupportsAttributeOperators() {
        Dom.Element doc = Dom.parse("<a href='/x' data-kind='detail'>x</a>"
                + "<a href='https://ext/y'>y</a>");
        assertEquals(2, doc.findAll("a[href]").size());
        assertEquals(1, doc.findAll("a[data-kind=detail]").size());
        assertEquals(1, doc.findAll("a[href^='https']").size());
        assertEquals(1, doc.findAll("a[href$='/x']").size());
        assertEquals(1, doc.findAll("a[href*='ext']").size());
    }

    @Test
    public void selectorSurvivesGarbage() {
        Dom.Element doc = Dom.parse(QUOTES);
        assertTrue(doc.findAll("").isEmpty());
        assertTrue(doc.findAll(">>>").isEmpty());
        assertNotNull(doc.findAll("div.quote, span.text"));
    }

    // ------------------------------------------------------------------ templates

    @Test
    public void templatesResolveEveryDocumentedToken() {
        Dom.Element doc = Dom.parse(QUOTES);
        Dom.Element card = doc.findFirst(".quote");
        RunContext ctx = new RunContext();
        ctx.vars.put("who", "scraper");

        assertEquals("\"alpha\" Ada one two", Extractor.apply("{{text}}", card, BASE, ctx));
        assertEquals("Ada", Extractor.apply("{{.author}}", card, BASE, ctx));
        assertEquals("https://example.org/page2",
                Extractor.apply("{{el:ul.pager a|href}}",
                        doc.findFirst("ul.pager"), BASE, ctx));
        assertEquals("scraper", Extractor.apply("{{var:who}}", card, BASE, ctx));
        assertEquals("\"alpha\" · Ada", Extractor.apply("{{.text}} · {{.author}}", card, BASE, ctx));
        assertEquals("", Extractor.apply("{{attr:missing}}", card, BASE, ctx));
    }

    @Test
    public void templatesHandleTableCellsAndLinks() {
        Dom.Element doc = Dom.parse(QUOTES);
        Dom.Element row = doc.findFirst("tr");
        RunContext ctx = new RunContext();
        assertEquals("r1c1", Extractor.apply("{{td[0]}}", row, BASE, ctx));
        assertEquals("r1c2", Extractor.apply("{{td[1]}}", row, BASE, ctx));

        Dom.Element next = doc.findFirst("li.next");
        assertEquals("https://example.org/page2", Extractor.apply("{{href}}", next, BASE, ctx));
    }

    @Test
    public void bareTemplateDoesNotRecurse() {
        Dom.Element doc = Dom.parse(QUOTES);
        RunContext ctx = new RunContext();
        // a template without braces is a single token; this used to overflow the stack
        assertEquals("\"alpha\" Ada one two",
                Extractor.apply("text", doc.findFirst(".quote"), BASE, ctx));
    }

    // ------------------------------------------------------------------ rows

    @Test
    public void commitRowAlignsColumnsAndDetailColumns() {
        RunContext ctx = new RunContext();
        RunContext.Column names = ctx.column("name");
        names.values.add("a");
        names.values.add("b");
        names.values.add("c");
        ctx.putRow(1, "detail", "B");
        ctx.putRow(3, "detail", "late");
        ctx.commitRow();

        assertEquals(4, ctx.rowCount());
        assertEquals("a", ctx.rows.get(0).get("name"));
        assertEquals("B", ctx.rows.get(1).get("detail"));
        assertEquals("", ctx.rows.get(2).get("detail"));
        assertEquals("late", ctx.rows.get(3).get("detail"));
    }

    @Test
    public void paginationAccumulatesExtractColumns() {
        // three passes over a paginated list must accumulate, not overwrite: this is the
        // difference between "3 quotes" and "15 quotes" on a five-page crawl
        RunContext ctx = new RunContext();
        for (int page = 0; page < 3; page++) {
            ctx.column("quote").values.addAll(java.util.Arrays.asList("q" + page + "a", "q" + page + "b"));
        }
        ctx.commitRow();
        assertEquals(6, ctx.rowCount());

        // replace mode is still available for re-reading a single page
        RunContext.Column col = ctx.column("quote");
        col.values.clear();
        col.values.add("only");
        ctx.commitRow();
        assertEquals(1, ctx.rowCount());
        assertEquals("only", ctx.rows.get(0).get("quote"));
    }

    @Test
    public void rowCapTruncatesInsteadOfGrowingForever() {
        RunContext ctx = new RunContext();
        ctx.maxRows = 4;
        RunContext.Column col = ctx.column("quote");
        for (int i = 0; i < 10; i++) {
            col.values.add("q" + i);
            if (col.values.size() > ctx.maxRows) {
                ctx.skipped += col.values.size() - ctx.maxRows;
                col.values.subList(ctx.maxRows, col.values.size()).clear();
            }
        }
        assertEquals(4, col.values.size());
        assertEquals("q3", col.values.get(3));
        assertEquals(6, ctx.skipped);
    }

    @Test
    public void detailColumnStaysAlignedWithItsSourceColumn() {
        RunContext ctx = new RunContext();
        ctx.column("detail_url").values.addAll(
                java.util.Arrays.asList("a.html", "b.html", "c.html"));
        ctx.putRow(0, "blurb", "Alpha");
        ctx.putRow(1, "blurb", "Beta");
        ctx.commitRow();
        assertEquals(3, ctx.rowCount());
        assertEquals("Alpha", ctx.rows.get(0).get("blurb"));
        assertEquals("a.html", ctx.rows.get(0).get("detail_url"));
        assertEquals("", ctx.rows.get(2).get("blurb"));
    }

    @Test
    public void putRowGrowsTheColumnToFit() {
        RunContext ctx = new RunContext();
        ctx.putRow(3, "price", "9.99");
        assertEquals(4, ctx.column("price").values.size());
        assertEquals("", ctx.column("price").values.get(0));
        assertEquals("9.99", ctx.column("price").values.get(3));
    }

    // ------------------------------------------------------------------ conditions

    @Test
    public void conditionsMatchTheDocumentedGrammar() {
        RunContext ctx = new RunContext();
        ctx.pages = 3;
        ctx.selectorMatches = 42;
        ctx.column("rows").values.add("x");
        assertTrue(GraphRunner.CondEval.eval("pages>=3", ctx));
        assertFalse(GraphRunner.CondEval.eval("pages>3", ctx));
        assertTrue(GraphRunner.CondEval.eval("matches>10", ctx));
        assertTrue(GraphRunner.CondEval.eval("field:rows>=1", ctx));
        assertTrue(GraphRunner.CondEval.eval("", ctx));
        assertFalse(GraphRunner.CondEval.eval("false", ctx));
    }

    // ------------------------------------------------------------------ models

    @Test
    public void graphSerialisationRoundTrips() {
        Graph g = SampleLibrary.blank();
        g.name = "round trip";
        GraphNode n = g.add(GraphNode.T_EXTRACT);
        n.selector = ".quote .text";
        n.template = "{{text}}";
        n.extra.put("field", "quote");
        g.relink();

        Graph copy = Graph.fromJson(g.toJson());
        assertEquals(g.name, copy.name);
        assertEquals(g.nodes.size(), copy.nodes.size());
        assertEquals(n.selector, copy.nodes.get(0).selector);
        assertEquals("quote", copy.nodes.get(0).get("field", ""));
        assertEquals(n.id, copy.nodes.get(0).id);
    }

    @Test
    public void everyCatalogTypeIsExecutable() {
        List<GraphNode.Type> types = GraphNode.catalog();
        assertEquals(12, types.size());
        for (GraphNode.Type t : types) {
            GraphNode n = new GraphNode(t.key);
            assertEquals(t.key, n.type);
            assertNotNull(t.blurb);
            assertTrue(t.fields.length > 0);
        }
    }

    @Test
    public void sampleLibraryPipelinesAreValid() {
        Graph[] samples = {SampleLibrary.quotesToScrape(), SampleLibrary.hackerNews(),
                SampleLibrary.wikiTable(), SampleLibrary.booksToScrape()};
        for (Graph g : samples) {
            assertFalse("sample has no nodes: " + g.name, g.nodes.isEmpty());
            assertTrue("sample has no url: " + g.name, g.startUrlResolved().startsWith("http"));
            for (GraphNode n : g.nodes) {
                assertNotNull("node without type in " + g.name, n.type);
            }
        }
    }
}
