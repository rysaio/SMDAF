package com.smdaf.app.feature.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.InputSource
import org.xmlpull.v1.XmlPullParser
import java.io.InputStream
import java.io.Reader
import java.io.StringReader
import javax.xml.parsers.DocumentBuilderFactory

class ReleaseFeedParserTest {
    @Test
    fun parsesGitHubReleasesAtomWithWhitespaceAndNestedTags() {
        val atom = """
            <?xml version="1.0" encoding="UTF-8"?>
            <feed xmlns="http://www.w3.org/2005/Atom" xmlns:media="http://search.yahoo.com/mrss/" xml:lang="en-US">
              <id>tag:github.com,2008:https://github.com/rysaio/SMDAF/releases</id>
              <link type="text/html" rel="alternate" href="https://github.com/rysaio/SMDAF/releases"/>
              <title>Release notes from SMDAF</title>
              <updated>2026-12-12T14:08:20Z</updated>
              <entry>
                <id>tag:github.com,2008:Repository/1471447935/v0.2.4-beta</id>
                <updated>2026-12-12T14:18:51Z</updated>
                <link rel="alternate" type="text/html" href="https://github.com/rysaio/SMDAF/releases/tag/v0.2.4-beta"/>
                <title>v0.2.4-beta</title>
                <content type="html">&lt;h2&gt;更新内容&lt;/h2&gt;&lt;p&gt;优化播放&lt;/p&gt;</content>
                <author>
                  <name>github-actions[bot]</name>
                </author>
                <media:thumbnail height="30" width="30" url="https://avatars.githubusercontent.com/in/15368?s=60&amp;v=4"/>
              </entry>
              <entry>
                <id>tag:github.com,2008:Repository/1471447935/v0.2.3</id>
                <link rel="alternate" type="text/html" href="https://github.com/rysaio/SMDAF/releases/tag/v0.2.3"/>
                <content type="html">old</content>
              </entry>
            </feed>
        """.trimIndent()

        val release = readLatestRelease(DomXmlPullParser(atom))

        assertNotNull(release)
        assertEquals("v0.2.4-beta", release!!.tag)
        assertEquals("0.2.4-beta", release.versionName)
        assertTrue(release.notesHtml.contains("更新内容"))
    }

    @Test
    fun skipsInvalidTagEntryAndReadsNextValidRelease() {
        val atom = """
            <?xml version="1.0" encoding="UTF-8"?>
            <feed xmlns="http://www.w3.org/2005/Atom">
              <entry>
                <link rel="alternate" type="text/html" href="https://github.com/rysaio/SMDAF/releases/tag/show"/>
                <content type="html">ignored</content>
              </entry>
              <entry>
                <link rel="alternate" type="text/html" href="https://github.com/rysaio/SMDAF/releases/tag/v0.2.3"/>
                <content type="html">valid notes</content>
              </entry>
            </feed>
        """.trimIndent()

        val release = readLatestRelease(DomXmlPullParser(atom))

        assertNotNull(release)
        assertEquals("v0.2.3", release!!.tag)
        assertEquals("valid notes", release.notesHtml)
    }

    @Test
    fun returnsNullWhenFeedHasNoValidRelease() {
        val atom = """
            <?xml version="1.0" encoding="UTF-8"?>
            <feed xmlns="http://www.w3.org/2005/Atom">
              <title>Release notes from SMDAF</title>
            </feed>
        """.trimIndent()

        assertNull(readLatestRelease(DomXmlPullParser(atom)))
    }
}

/**
 * 基于标准 DOM 的 XmlPullParser 测试适配器，严格还原 Android KXmlParser 的 depth 语义：
 * - START_TAG / END_TAG 处于元素自身 depth（1-based）
 * - TEXT（包括标签间的缩进空白）沿用父元素 depth
 */
private class DomXmlPullParser(xml: String) : XmlPullParser {
    private data class Event(
        val type: Int,
        val depth: Int,
        val name: String? = null,
        val text: String? = null,
        val attributes: Map<String, String> = emptyMap(),
    )

    private val events: List<Event>
    private var cursor: Int = -1

    init {
        val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        val document = factory.newDocumentBuilder().parse(InputSource(StringReader(xml)))
        val collected = mutableListOf<Event>()
        fun visit(node: Node, parentDepth: Int) {
            when (node.nodeType) {
                Node.ELEMENT_NODE -> {
                    val element = node as Element
                    val depth = parentDepth + 1
                    val attrs = buildMap {
                        val map = element.attributes
                        for (i in 0 until map.length) {
                            val attr = map.item(i)
                            put(attr.localName ?: attr.nodeName, attr.nodeValue)
                        }
                    }
                    val localName = element.localName ?: element.tagName
                    collected += Event(XmlPullParser.START_TAG, depth, name = localName, attributes = attrs)
                    val children = element.childNodes
                    for (i in 0 until children.length) {
                        visit(children.item(i), depth)
                    }
                    collected += Event(XmlPullParser.END_TAG, depth, name = localName)
                }
                Node.TEXT_NODE, Node.CDATA_SECTION_NODE -> {
                    collected += Event(XmlPullParser.TEXT, parentDepth, text = node.nodeValue)
                }
            }
        }
        visit(document.documentElement, 0)
        collected += Event(XmlPullParser.END_DOCUMENT, 0)
        events = collected
    }

    private val current: Event? get() = events.getOrNull(cursor)

    override fun next(): Int {
        if (cursor + 1 < events.size) cursor++
        return getEventType()
    }

    override fun nextText(): String {
        check(getEventType() == XmlPullParser.START_TAG)
        val result = StringBuilder()
        while (next() != XmlPullParser.END_TAG) {
            if (getEventType() == XmlPullParser.TEXT) result.append(current?.text.orEmpty())
        }
        return result.toString()
    }

    override fun getEventType(): Int = current?.type ?: XmlPullParser.START_DOCUMENT
    override fun getDepth(): Int = current?.depth ?: 0
    override fun getName(): String? = current?.name
    override fun getText(): String? = current?.text
    override fun getAttributeValue(namespace: String?, name: String): String? = current?.attributes?.get(name)

    override fun setFeature(name: String?, state: Boolean) = Unit
    override fun getFeature(name: String?): Boolean = false
    override fun setProperty(name: String?, value: Any?) = Unit
    override fun getProperty(name: String?): Any? = null
    override fun setInput(inReader: Reader?) = Unit
    override fun setInput(inputStream: InputStream?, inputEncoding: String?) = Unit
    override fun getInputEncoding(): String? = null
    override fun defineEntityReplacementText(entityName: String?, replacementText: String?) = Unit
    override fun getNamespaceCount(depth: Int): Int = 0
    override fun getNamespacePrefix(pos: Int): String? = null
    override fun getNamespaceUri(pos: Int): String? = null
    override fun getNamespace(prefix: String?): String? = null
    override fun getPositionDescription(): String = ""
    override fun getLineNumber(): Int = -1
    override fun getColumnNumber(): Int = -1
    override fun isWhitespace(): Boolean = current?.text?.isBlank() == true
    override fun getTextCharacters(holderForStartAndLength: IntArray?): CharArray? = null
    override fun getNamespace(): String = ""
    override fun getPrefix(): String? = null
    override fun isEmptyElementTag(): Boolean = false
    override fun getAttributeCount(): Int = current?.attributes?.size ?: 0
    override fun getAttributeNamespace(index: Int): String = ""
    override fun getAttributeName(index: Int): String = current?.attributes?.keys?.elementAt(index).orEmpty()
    override fun getAttributePrefix(index: Int): String? = null
    override fun getAttributeType(index: Int): String = "CDATA"
    override fun isAttributeDefault(index: Int): Boolean = false
    override fun getAttributeValue(index: Int): String = current?.attributes?.values?.elementAt(index).orEmpty()
    override fun nextToken(): Int = next()
    override fun require(type: Int, namespace: String?, name: String?) = Unit
    override fun nextTag(): Int = next()
}
