package app.shixu.feature.schedule.importing

import app.shixu.core.network.generated.models.SchedulePresentation.AttributeTag
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.xml.sax.SAXException
import java.io.ByteArrayOutputStream
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ScheduleWorkbookTest {
    @Test
    fun readsVisibleWorksheetsSharedAndInlineStringsAndExcel1904Dates() {
        val day = LocalDate.of(2026, 12, 10)
        val serial = ChronoUnit.DAYS.between(LocalDate.of(1904, 1, 1), day)
        val workbook = ScheduleWorkbook.open(book(
            date1904 = true,
            sheet = """
                <worksheet><sheetData>
                  <row><c r="A1" t="inlineStr"><is><t>课程工作表</t></is></c></row>
                  <row><c r="A2" t="s"><v>0</v></c><c r="C2" t="s"><v>1</v></c>
                     <c r="D2" t="s"><v>2</v></c><c r="E2" t="s"><v>3</v></c>
                     <c r="F2" t="inlineStr"><is><t>属性标签</t></is></c></row>
                  <row><c r="A3" t="s"><v>4</v></c><c r="C3" s="1" t="n"><v>$serial</v></c>
                     <c r="D3" s="2"><v>0.5</v></c><c r="E3" s="2"><v>0.5625</v></c>
                     <c r="F3" t="inlineStr"><is><t>上课学习</t></is></c></row>
                </sheetData></worksheet>
            """.trimIndent(),
        ))
        assertEquals(listOf("说明", "本周日程"), workbook.sheetNames)
        assertEquals("仅供说明", workbook.readSheet(0).single().single())
        val rows = workbook.readSheet(1)
        assertEquals("", rows.last()[1])
        val request = ScheduleImportParser.parseWorksheet(rows, ZoneId.of("Asia/Shanghai")).single().request!!
        assertEquals("进度评审", request.title)
        assertEquals(AttributeTag.study, request.presentation?.attributeTag)
        assertEquals(OffsetDateTime.parse("2026-12-10T12:00:00+08:00"), request.startAt)
        assertEquals(OffsetDateTime.parse("2026-12-10T13:30:00+08:00"), request.endAt)
    }

    @Test
    fun readsCustomDateTimeAndCachedCellValuesIn1900Workbook() {
        val day = LocalDate.of(2026, 12, 11)
        val serial = ChronoUnit.DAYS.between(LocalDate.of(1899, 12, 30), day)
        val workbook = ScheduleWorkbook.open(book(
            date1904 = false,
            sheet = """
                <worksheet><sheetData>
                  <row><c r="A1" t="s"><v>0</v></c><c r="B1" t="s"><v>2</v></c><c r="C1" t="s"><v>3</v></c></row>
                  <row><c r="A2" t="s"><v>4</v></c>
                    <c r="B2" s="3"><f>A1</f><v>${serial + 0.25}</v></c>
                    <c r="C2" s="3"><v>${serial + 0.3125}</v></c></row>
                </sheetData></worksheet>
            """.trimIndent(),
        ))
        val request = ScheduleImportParser.parseWorksheet(workbook.readSheet(1), ZoneId.of("Asia/Shanghai")).single().request!!
        assertEquals(OffsetDateTime.parse("2026-12-11T06:00:00+08:00"), request.startAt)
        assertEquals(OffsetDateTime.parse("2026-12-11T07:30:00+08:00"), request.endAt)
    }

    @Test
    fun rejectsXmlDocumentTypeDeclarationsBeforeParsingWorksheetContent() {
        val workbook = ScheduleWorkbook.open(book(false, """
            <!DOCTYPE worksheet [<!ENTITY text "unexpected">]>
            <worksheet><sheetData><row><c><v>&text;</v></c></row></sheetData></worksheet>
        """.trimIndent()))
        assertThrows(SAXException::class.java) { workbook.readSheet(1) }
    }

    private fun book(date1904: Boolean, sheet: String): ByteArray {
        val files = mapOf(
            "xl/workbook.xml" to """
                <workbook xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
                  <workbookPr date1904="$date1904"/><sheets>
                    <sheet name="说明" r:id="rId1"/><sheet name="本周日程" r:id="rId2"/>
                    <sheet name="隐藏" state="hidden" r:id="rId3"/>
                  </sheets>
                </workbook>
            """.trimIndent(),
            "xl/_rels/workbook.xml.rels" to """
                <Relationships>
                  <Relationship Id="rId1" Type="urn:test/worksheet" Target="worksheets/sheet1.xml"/>
                  <Relationship Id="rId2" Type="urn:test/worksheet" Target="/xl/worksheets/sheet2.xml"/>
                  <Relationship Id="rId3" Type="urn:test/worksheet" Target="worksheets/sheet3.xml"/>
                </Relationships>
            """.trimIndent(),
            "xl/sharedStrings.xml" to """
                <sst><si><t>日程名称</t></si><si><t>日期</t></si><si><t>开始时间</t></si><si><t>结束时间</t></si>
                <si><r><t>进度</t></r><r><t>评审</t></r></si></sst>
            """.trimIndent(),
            "xl/styles.xml" to """
                <styleSheet><numFmts><numFmt numFmtId="164" formatCode="yyyy-mm-dd hh:mm:ss"/></numFmts>
                <cellXfs><xf numFmtId="0"/><xf numFmtId="14"/><xf numFmtId="21"/><xf numFmtId="164"/></cellXfs></styleSheet>
            """.trimIndent(),
            "xl/worksheets/sheet1.xml" to """<worksheet><sheetData><row><c t="inlineStr"><is><t>仅供说明</t></is></c></row></sheetData></worksheet>""",
            "xl/worksheets/sheet2.xml" to sheet,
            "xl/worksheets/sheet3.xml" to """<worksheet/>""",
        )
        val buffer = ByteArrayOutputStream()
        ZipOutputStream(buffer).use { zip ->
            files.forEach { (path, contents) ->
                zip.putNextEntry(ZipEntry(path))
                zip.write(contents.toByteArray())
                zip.closeEntry()
            }
        }
        return buffer.toByteArray()
    }
}
