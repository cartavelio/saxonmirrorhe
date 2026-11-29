package internaltests;

import net.sf.saxon.Configuration;
import net.sf.saxon.event.*;
import net.sf.saxon.om.*;
import net.sf.saxon.s9api.*;
import net.sf.saxon.trans.XPathException;
import net.sf.saxon.tree.linked.DocumentImpl;
import net.sf.saxon.tree.linked.ElementImpl;
import net.sf.saxon.tree.linked.LinkedTreeBuilder;
import net.sf.saxon.type.SchemaType;
import org.junit.jupiter.api.Test;
import org.xml.sax.InputSource;
import org.xml.sax.XMLReader;
import org.xml.sax.helpers.AttributesImpl;
import org.xml.sax.helpers.LocatorImpl;

import javax.xml.parsers.SAXParserFactory;
import javax.xml.transform.sax.SAXSource;
import javax.xml.transform.stream.StreamSource;
import java.io.StringReader;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Attribute locations outlive SAX events, parsers, and stylesheet compilation. */
public class SaxAttributeLocationTest {
    private static final String FIRST = "https://example.test/first.xml";
    private static final String SECOND = "https://example.test/second.xml";

    private static ReceivingContentHandler handler(Receiver receiver) {
        ReceivingContentHandler handler = new ReceivingContentHandler();
        handler.setPipelineConfiguration(receiver.getPipelineConfiguration());
        handler.setReceiver(receiver);
        return handler;
    }

    private static XMLReader parser() throws Exception {
        SAXParserFactory factory = SAXParserFactory.newInstance();
        factory.setNamespaceAware(true);
        return factory.newSAXParser().getXMLReader();
    }

    private static InputSource input(String xml, String systemId) {
        InputSource source = new InputSource(new StringReader(xml));
        source.setSystemId(systemId);
        return source;
    }

    private static void assertLocation(Location actual, String systemId, int line, int column) {
        assertEquals(systemId, actual.getSystemId());
        assertEquals(line, actual.getLineNumber());
        assertEquals(column, actual.getColumnNumber());
    }

    @Test
    public void retainedAttributesSurviveLocatorAdvancementAndHandlerReuse() throws Exception {
        PipelineConfiguration pipe = new Configuration().makePipelineConfiguration();
        List<AttributeMap> retained = new ArrayList<>();
        List<Location> elementLocations = new ArrayList<>();
        ReceivingContentHandler handler = handler(new Sink(pipe) {
            @Override
            public void startElement(NodeName name, SchemaType type, AttributeMap attributes,
                                     NamespaceMap namespaces, Location location, int properties) {
                retained.add(attributes);
                elementLocations.add(location);
            }
        });
        LocatorImpl locator = new LocatorImpl();
        locator.setSystemId(FIRST);
        locator.setLineNumber(3);
        locator.setColumnNumber(27);
        handler.setDocumentLocator(locator);
        AttributesImpl attributes = new AttributesImpl();
        attributes.addAttribute("", "a", "a", "CDATA", "one");
        attributes.addAttribute("", "b", "b", "CDATA", "two");
        handler.startDocument();
        handler.startElement("", "root", "root", attributes);
        Location saved = retained.get(0).itemAt(0).getLocation();
        assertLocation(saved, FIRST, 3, 27);
        assertSame(saved, retained.get(0).itemAt(1).getLocation());
        assertInstanceOf(ReceivingContentHandler.LocalLocator.class, elementLocations.get(0));
        locator.setSystemId(SECOND);
        locator.setLineNumber(90);
        locator.setColumnNumber(2);
        assertLocation(saved, FIRST, 3, 27);
        assertLocation(elementLocations.get(0), SECOND, 90, 2);
        handler.endElement("", "root", "root");
        handler.endDocument();
        handler.startDocument();
        handler.startElement("", "again", "again", attributes);
        handler.endElement("", "again", "again");
        handler.endDocument();
        assertLocation(saved, FIRST, 3, 27);
        assertLocation(retained.get(1).itemAt(0).getLocation(), SECOND, 90, 2);
        assertFalse(saved instanceof ReceivingContentHandler.LocalLocator);
        assertSame(saved, saved.saveLocation());
    }

    private static DocumentImpl parse(XMLReader parser, PipelineConfiguration pipe,
                                      String xml, String systemId) throws Exception {
        LinkedTreeBuilder builder = new LinkedTreeBuilder(pipe);
        builder.setLineNumbering(true);
        builder.setSystemId(systemId);
        ReceivingContentHandler handler = handler(new ProxyReceiver(builder) {
            @Override
            public void startElement(NodeName name, SchemaType type, AttributeMap attributes,
                                     NamespaceMap namespaces, Location location, int properties)
                    throws XPathException {
                assertInstanceOf(ReceivingContentHandler.LocalLocator.class, location);
                for (AttributeInfo attribute : attributes) {
                    assertLocation(attribute.getLocation(), location.getSystemId(),
                                   location.getLineNumber(), location.getColumnNumber());
                }
                super.startElement(name, type, attributes, namespaces, location, properties);
            }
        });
        parser.setContentHandler(handler);
        parser.setDTDHandler(handler);
        parser.setProperty("http://xml.org/sax/properties/lexical-handler", handler);
        parser.parse(input(xml, systemId));
        return (DocumentImpl) builder.getCurrentRoot();
    }

    @Test
    public void linkedTreeAttributesStayDetachedAfterParserReuse() throws Exception {
        XMLReader parser = parser();
        PipelineConfiguration pipe = new Configuration().makePipelineConfiguration();
        String xml = "<root\n a='one' b='two'>\n <child c='three'/>\n</root>";
        DocumentImpl tree = parse(parser, pipe, xml, FIRST);
        ElementImpl root = tree.getDocumentElement();
        Location saved = root.attributes().itemAt(0).getLocation();
        assertLocation(saved, FIRST, 2, 18);
        assertFalse(saved instanceof ReceivingContentHandler.LocalLocator);
        assertSame(saved, root.attributes().itemAt(1).getLocation());
        assertEquals(2, root.getLineNumber());
        DocumentImpl next = parse(parser, pipe, "<other x='four'/>", SECOND);
        assertLocation(saved, FIRST, 2, 18);
        assertLocation(next.getDocumentElement().attributes().itemAt(0).getLocation(), SECOND, 1, 18);
        assertFalse(next.getDocumentElement().attributes().itemAt(0).getLocation()
                            instanceof ReceivingContentHandler.LocalLocator);
    }

    @Test
    public void externalEntitiesKeepReceiverDepthBaseUrisAndUnparsedEntities() throws Exception {
        XMLReader parser = parser();
        String entityId = "https://example.test/entities/part.xml";
        parser.setEntityResolver((publicId, systemId) ->
                input("<part a='one'><nested b='two'/></part>", entityId));
        DocumentImpl tree = parse(parser, new Configuration().makePipelineConfiguration(),
                "<!DOCTYPE root [<!ENTITY part SYSTEM 'entities/part.xml'>\n"
                + "<!NOTATION image SYSTEM 'image'><!ENTITY logo SYSTEM 'logo.png' NDATA image>]>\n"
                + "<root a='zero'>&part;<tail b='three'/></root>", FIRST);
        ElementImpl root = tree.getDocumentElement();
        ElementImpl part = (ElementImpl) root.iterateAxis(AxisInfo.CHILD).next();
        ElementImpl nested = (ElementImpl) part.iterateAxis(AxisInfo.CHILD).next();
        ElementImpl tail = (ElementImpl) part.getNextSibling();
        assertTrue(tree.isTopWithinEntity(part));
        assertFalse(tree.isTopWithinEntity(nested));
        assertFalse(tree.isTopWithinEntity(tail));
        assertEquals(entityId, part.getBaseURI());
        assertEquals(entityId, nested.getBaseURI());
        assertEquals(FIRST, tail.getBaseURI());
        assertEquals(entityId, part.attributes().itemAt(0).getLocation().getSystemId());
        assertEquals(FIRST, tail.attributes().itemAt(0).getLocation().getSystemId());
        assertEquals("https://example.test/logo.png", tree.getUnparsedEntity("logo")[0]);
    }

    @Test
    public void compiledStylesheetSurvivesParserReuseAndRepeatedTransforms() throws Exception {
        Processor processor = new Processor(false);
        XMLReader parser = parser();
        XsltCompiler compiler = processor.newXsltCompiler();
        XsltExecutable executable = compiler.compile(new SAXSource(parser, input(
                "<xsl:stylesheet xmlns:xsl='http://www.w3.org/1999/XSL/Transform' version='3.0'>\n"
                + "<xsl:output method='text'/>\n"
                + "<xsl:template match='/'><xsl:value-of select='/root/@a'/></xsl:template>\n"
                + "</xsl:stylesheet>", "https://example.test/style.xsl")));
        compiler.compile(new SAXSource(parser, input(
                "<xsl:stylesheet xmlns:xsl='http://www.w3.org/1999/XSL/Transform' version='3.0'/>",
                "https://example.test/other.xsl")));
        Xslt30Transformer transformer = executable.load30();
        for (int i = 0; i < 3; i++) {
            StringWriter result = new StringWriter();
            transformer.transform(new StreamSource(new StringReader("<root a='" + i + "'/>")),
                                  processor.newSerializer(result));
            assertEquals(Integer.toString(i), result.toString());
        }
    }

    @Test
    public void staticDiagnosticsKeepCodeSeverityAndSourceLocation() throws Exception {
        XsltCompiler compiler = new Processor(false).newXsltCompiler();
        List<XmlProcessingError> errors = new ArrayList<>();
        compiler.setErrorReporter(errors::add);
        XMLReader parser = parser();
        String systemId = "https://example.test/invalid.xsl";
        assertThrows(SaxonApiException.class, () -> compiler.compile(new SAXSource(parser, input(
                "<xsl:stylesheet xmlns:xsl='http://www.w3.org/1999/XSL/Transform' version='3.0'>\n"
                + "<xsl:template match='/'>\n"
                + "<xsl:value-of select='missing()'/>\n"
                + "</xsl:template>\n</xsl:stylesheet>", systemId))));
        assertEquals(1, errors.size());
        XmlProcessingError error = errors.get(0);
        assertEquals("XPST0017", error.getErrorCode().getLocalName());
        assertFalse(error.isWarning());
        Location location = error.getLocation().saveLocation();
        // Saxon's static expression diagnostic uses column zero for this error.
        assertLocation(location, systemId, 3, 0);
        compiler.compile(new SAXSource(parser, input(
                "<xsl:stylesheet xmlns:xsl='http://www.w3.org/1999/XSL/Transform' version='3.0'/>",
                SECOND)));
        assertLocation(error.getLocation(), systemId, 3, 0);
    }
}
