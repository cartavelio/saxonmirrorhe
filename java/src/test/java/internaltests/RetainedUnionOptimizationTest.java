package internaltests;

import net.sf.saxon.expr.Expression;
import net.sf.saxon.expr.Operand;
import net.sf.saxon.expr.instruct.TemplateRule;
import net.sf.saxon.pattern.GeneralNodePattern;
import net.sf.saxon.pattern.UnionPattern;
import net.sf.saxon.pattern.VennPattern;
import net.sf.saxon.s9api.*;
import net.sf.saxon.trans.rules.Rule;
import org.junit.jupiter.api.Test;

import javax.xml.transform.stream.StreamSource;
import java.io.StringReader;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Synthetic regressions for optimization beneath an explicit-priority union. */
public class RetainedUnionOptimizationTest {
    private static final String INPUT = "<r><x id='1'/><a/><x id='2'/><x id='3'/><b/></r>";

    @Test
    public void publicIndexRuleOptimizesAndPreservesTheSyntheticTable() throws Exception {
        Processor processor = new Processor(false);
        XsltExecutable sheet = processor.newXsltCompiler().compile(new StreamSource(
                getClass().getResource("/internaltests/retained-union.xsl").toExternalForm()));
        List<Rule> rules = new ArrayList<>();
        sheet.getUnderlyingCompiledStylesheet().getRuleManager().obtainMode(new QName("custom-1").getStructuredQName(), false)
                .getActivePart().processRules(rules::add);
        for (Rule rule : rules) {
            assertVennParents(rule.getPattern());
            assertEquals(0, generalPatterns(rule.getPattern()), "The index union's children must be optimized");
        }
        String input = "<hub xmlns=\"http://docbook.org/ns/docbook\"><chapter><title role=\"heading\">Synthetic table</title>"
                + "<informaltable><tgroup cols=\"4\"><tbody>"
                + ("<row>" + "<entry><para><phrase>Cell</phrase> synthetic text.</para></entry>".repeat(4) + "</row>").repeat(512)
                + "</tbody></tgroup></informaltable></chapter>"
                + "<index><title>Standalone</title></index>"
                + "<section><title role=\"abcindex\">Index</title><para role=\"abcindexstatic\">Example</para></section>"
                + "<section><title role=\"heading\">Heading</title><para role=\"abcindexstatic\">Alpha</para>"
                + "<para role=\"abcindextext\">Entry</para></section></hub>";
        XsltTransformer transformer = sheet.load();
        transformer.setInitialMode(new QName("custom-1"));
        transformer.setSource(new StreamSource(new StringReader(input)));
        StringWriter result = new StringWriter();
        Serializer serializer = processor.newSerializer(result);
        serializer.setOutputProperty(Serializer.Property.OMIT_XML_DECLARATION, "yes");
        serializer.setOutputProperty(Serializer.Property.INDENT, "no");
        transformer.setDestination(serializer);
        transformer.transform();
        assertEquals(input.replace("<index>", "<index rule-probe=\"matched\">")
                .replace("<section>", "<section rule-probe=\"matched\">"), result.toString());
    }

    @Test
    public void nestedUnionOptimizesAnInferredBooleanPredicate() throws Exception {
        XsltExecutable sheet = compile("<xsl:variable name='enabled' select='true()'/>",
                "a | b | x[$enabled]", "", "");
        List<Rule> rules = new ArrayList<>();
        sheet.getUnderlyingCompiledStylesheet().getRuleManager().getUnnamedMode().processRules(rules::add);
        assertEquals(1, rules.size(), "The explicit-priority union stays one registered rule");
        Rule rule = rules.get(0);
        assertEquals(3.0, rule.getPriority());
        assertInstanceOf(UnionPattern.class, rule.getPattern());
        assertSame(rule.getPattern(), ((TemplateRule) rule.getAction()).getMatchPattern());
        assertEquals(0, generalPatterns(rule.getPattern()),
                "The boolean predicate must not retain an ancestor/sibling search");
        assertEquals("x1ax2x3b", transform(sheet, INPUT, null, null));
    }

    @Test
    public void dynamicNumericAndBooleanPredicatesKeepTheirDifferentMeanings() throws Exception {
        XsltExecutable sheet = compile("<xsl:param name='selector' select='2'/>",
                "a | x[$selector] | b", "", "");
        assertEquals("ax2b", transform(sheet, INPUT, null, new XdmAtomicValue(2)));
        assertEquals("x1ax2x3b", transform(sheet, INPUT, null, new XdmAtomicValue(true)));
        assertEquals("ab", transform(sheet, INPUT, null, new XdmAtomicValue(false)));
        assertEquals("x1ab", transform(sheet, INPUT, null, new XdmAtomicValue(1)));
    }

    @Test
    public void currentAndQuantifiedLocalsSurviveModeCopiesAndRepeatedUse() throws Exception {
        XsltExecutable sheet = compile("<xsl:variable name='enabled' select='true()'/>",
                "a | b | x[@id = current()/@id][every $v in @* satisfies string($v) ne 'no'][$enabled]",
                " mode='m n'", "");
        for (String mode : new String[]{"m", "n", "m", "n"}) {
            assertEquals("x1ax2x3b", transform(sheet, INPUT, mode, null));
            assertEquals("ab", transform(sheet, "<r><x id='no'/><a/><b/></r>", mode, null));
        }
    }

    @Test
    public void priorityAndDeclarationOrderStillControlNextMatch() throws Exception {
        XsltExecutable sheet = compile("<xsl:mode on-multiple-match='use-last'/>",
                "x[@id] | x[true()]", "",
                "<xsl:template match='x' priority='4'>H<xsl:next-match/></xsl:template>"
                        + "<xsl:template match='x' priority='3'>L<xsl:next-match/></xsl:template>");
        assertEquals("HLx1", transform(sheet, "<x id='1'/>", null, null));
    }

    @Test
    public void nestedIntersectionAndDifferenceKeepTheirMembershipTests() throws Exception {
        XsltExecutable sheet = compile("<xsl:variable name='enabled' select='true()'/>",
                "(@* except @skip) | (@* intersect @keep) | x[$enabled]", "",
                "<xsl:template match='/'><xsl:apply-templates select='r/@*, r/x'/></xsl:template>"
                        + "<xsl:template match='@*' priority='-1'/>");
        assertEquals("keepotherx", transform(sheet, "<r keep='yes' skip='no' other='v'><x/></r>", null, null));
    }

    private static int generalPatterns(Expression expression) {
        int count = expression instanceof GeneralNodePattern ? 1 : 0;
        for (Operand operand : expression.operands()) {
            count += generalPatterns(operand.getChildExpression());
        }
        return count;
    }

    private static void assertVennParents(Expression expression) {
        if (expression instanceof VennPattern) {
            VennPattern venn = (VennPattern) expression;
            assertSame(venn, venn.getLHS().getParentExpression());
            assertSame(venn, venn.getRHS().getParentExpression());
            assertVennParents(venn.getLHS());
            assertVennParents(venn.getRHS());
        }
    }

    private static XsltExecutable compile(String declarations, String match, String modes, String later) throws Exception {
        Processor processor = new Processor(false);
        String style = "<xsl:stylesheet version='3.0' xmlns:xsl='http://www.w3.org/1999/XSL/Transform'>"
                + "<xsl:output method='text'/>" + declarations
                + "<xsl:template match=\"" + match + "\" priority='3'" + modes + ">"
                + "<xsl:value-of select='concat(local-name(), @id)'/>"
                + "</xsl:template>" + later + "</xsl:stylesheet>";
        StreamSource source = new StreamSource(new StringReader(style));
        source.setSystemId("urn:saxon-test:retained-union");
        return processor.newXsltCompiler().compile(source);
    }

    private static String transform(XsltExecutable sheet, String input, String mode, XdmAtomicValue selector) throws Exception {
        XsltTransformer transformer = sheet.load();
        if (mode != null) {
            transformer.setInitialMode(new QName(mode));
        }
        if (selector != null) {
            transformer.setParameter(new QName("selector"), selector);
        }
        transformer.setSource(new StreamSource(new StringReader(input)));
        StringWriter result = new StringWriter();
        transformer.setDestination(sheet.getProcessor().newSerializer(result));
        transformer.transform();
        return result.toString();
    }
}
