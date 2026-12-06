<xsl:stylesheet version="2.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
 xmlns:xs="http://www.w3.org/2001/XMLSchema" xmlns:hub="http://transpect.io/hub"
 xpath-default-namespace="http://docbook.org/ns/docbook" exclude-result-prefixes="xs hub">
 <!-- Public reduced index-rule diagnostic with wholly generated input.
      No manuscript data or derivative was used. -->
 <xsl:variable name="create-index-at-general-headings" select="true()"/>
 <xsl:variable name="index-heading-regex" as="xs:string" select="'^abcindex$'"/>
 <xsl:variable name="hub:hierarchy-role-regexes-x" as="xs:string+" select="'^heading$'"/>
 <xsl:variable name="index-static-regex" as="xs:string" select="'^abcindexstatic'"/>
 <xsl:variable name="index-static-level-regex" as="xs:string" select="''"/>
 <xsl:variable name="index-text-regex" as="xs:string" select="'^abcindextext$'"/>
 <xsl:variable name="pi-allowed-in-index" select="'IndexLetters'"/>
 <xsl:template match="@*|node()" mode="custom-1" priority="-1">
  <xsl:copy><xsl:apply-templates select="@*|node()" mode="#current"/></xsl:copy>
 </xsl:template>
 <xsl:template match="*[self::part
                        |self::chapter
                        |self::section
                        |self::appendix]
                        [info/title[matches(@role, $index-heading-regex)]
                        |title[matches(@role, $index-heading-regex)]]
                      |*[self::index]
                      |*[self::part
                        |self::chapter
                        |self::section
                        |self::appendix]
                        [title[matches(@role, string-join($hub:hierarchy-role-regexes-x, '|'))]]
                        [para[matches(@role,concat($index-static-regex,$index-static-level-regex,'$'))]]
                                      [every $p in * satisfies $p[self::para[matches(@role,$index-static-regex)]
                                                                or self::para[matches(@role,$index-text-regex)] or self::para[processing-instruction()[matches(.,$pi-allowed-in-index)]]
                                                                or self::title]]
                        [$create-index-at-general-headings]" mode="custom-1" priority="3">
  <xsl:copy><xsl:attribute name="rule-probe">matched</xsl:attribute><xsl:apply-templates select="@*|node()" mode="#current"/></xsl:copy>
 </xsl:template>
</xsl:stylesheet>
