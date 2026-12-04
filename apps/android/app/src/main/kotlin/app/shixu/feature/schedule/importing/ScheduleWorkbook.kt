package app.shixu.feature.schedule.importing

import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.ext.DefaultHandler2
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.URI
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.zip.ZipInputStream
import javax.xml.parsers.SAXParserFactory
import kotlin.math.roundToLong

internal class ScheduleWorkbook private constructor(
    private val files: Map<String, ByteArray>,
    private val worksheets: List<Sheet>,
    private val sharedStrings: List<String>,
    private val numberStyles: List<CellKind>,
    private val date1904: Boolean,
) {
    private data class Sheet(val name: String, val path: String)
    private data class SheetReference(val name: String, val relationship: String, val hidden: Boolean)
    private enum class CellKind { TEXT, DATE, TIME, DATE_TIME }

    val sheetNames: List<String> = worksheets.map { it.name }

    fun readSheet(index: Int): List<List<String>> {
        val sheet = worksheets.getOrNull(index) ?: throw IllegalArgumentException("未找到此工作表")
        val handler = SheetHandler()
        parseXml(files.getValue(sheet.path), handler)
        return handler.rows
    }

    private inner class SheetHandler : WorkbookXmlHandler() {
        val rows = mutableListOf<List<String>>()
        private val row = mutableListOf<String>()
        private val value = StringBuilder()
        private var column = 0
        private var cellColumn = 0
        private var cellType = ""
        private var style: Int? = null
        private var collecting = false

        override fun startElement(uri: String, local: String, name: String, attributes: Attributes) {
            when (element(local, name)) {
                "row" -> { row.clear(); column = 0 }
                "c" -> {
                    value.clear()
                    cellType = attributes.getValue("t").orEmpty()
                    style = attributes.getValue("s")?.toIntOrNull()
                    cellColumn = attributes.getValue("r")?.let(::columnOf) ?: column
                    column = cellColumn + 1
                }
                "v", "t" -> collecting = true
            }
        }

        override fun characters(ch: CharArray, start: Int, length: Int) {
            if (collecting) value.append(ch, start, length)
        }

        override fun endElement(uri: String, local: String, name: String) {
            when (element(local, name)) {
                "v", "t" -> collecting = false
                "c" -> finishCell()
                "row" -> if (row.isNotEmpty()) {
                    require(rows.size < 2016) { "工作表最多支持 2000 条日程，请分批导入" }
                    rows.add(row.toList())
                }
            }
        }

        private fun finishCell() {
            val content = value.toString()
            if (content.isBlank()) return
            val pickedStyle = style?.let { numberStyles.getOrNull(it) } ?: CellKind.TEXT
            val text = when (cellType) {
                "s" -> content.toIntOrNull()?.let { sharedStrings.getOrNull(it) }
                    ?: throw IllegalArgumentException("工作表包含无效的共享字符串")
                "", "n" -> excelDateOrTime(content, pickedStyle)
                "e" -> content
                else -> content
            }
            require(cellColumn in 0..63) { "工作表最多支持前 64 列有内容的单元格" }
            while (row.size <= cellColumn) row.add("")
            row[cellColumn] = text
        }
    }

    private fun excelDateOrTime(value: String, kind: CellKind): String {
        if (kind == CellKind.TEXT) return value
        val serial = value.toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0.0 && it <= 2_958_465.0 } ?: return value
        val totalSeconds = (serial * 86_400).roundToLong()
        val day = totalSeconds / 86_400
        val clock = LocalTime.ofSecondOfDay(totalSeconds % 86_400)
        val time = sheetClock.format(clock)
        if (kind == CellKind.TIME) return time
        if (!date1904 && day == 60L) return "1900-02-29"
        val calendarBase = if (date1904) LocalDate.of(1904, 1, 1) else if (day < 60) LocalDate.of(1899, 12, 31) else LocalDate.of(1899, 12, 30)
        val date = calendarBase.plusDays(day)
        return if (kind == CellKind.DATE) date.toString() else "$date $time"
    }

    companion object {
        private const val XML_LIMIT = 24 * 1024 * 1024
        private val sheetClock = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.ROOT)
        private val customFormatLiterals = Regex("""("[^"]*"|\\.|_.|\*.)""")
        private val bracketedFormat = Regex("""\[[^]]*]""")

        fun open(bytes: ByteArray): ScheduleWorkbook {
            val files = extractXml(bytes)
            val bookXml = requireNotNull(files["xl/workbook.xml"]) { "无法读取 Excel 工作簿" }
            val relationsXml = requireNotNull(files["xl/_rels/workbook.xml.rels"]) { "Excel 工作簿缺少工作表索引" }
            val book = readBook(bookXml)
            val paths = readRelationships(relationsXml)
            val sheets = book.first.mapNotNull { ref ->
                paths[ref.relationship]?.takeIf(files::containsKey)?.let { ref to Sheet(ref.name, it) }
            }
            val visible = sheets.filterNot { it.first.hidden }.map { it.second }
            require(visible.isNotEmpty()) { "Excel 工作簿没有可见日程工作表" }
            val strings = files["xl/sharedStrings.xml"]?.let(::readSharedStrings).orEmpty()
            val styles = files["xl/styles.xml"]?.let(::readStyles).orEmpty()
            return ScheduleWorkbook(files, visible, strings, styles, book.second)
        }

        private fun extractXml(bytes: ByteArray): Map<String, ByteArray> {
            require(bytes.size in 1..IMPORT_FILE_LIMIT) { "请选择不超过 5 MB 的非空文件" }
            val files = mutableMapOf<String, ByteArray>()
            val buffer = ByteArray(16_384)
            var expanded = 0
            var entries = 0
            ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    require(++entries <= 4096) { "Excel 工作簿内容过多，请分批导入" }
                    val name = entry.name
                    val want = name == "xl/workbook.xml" || name == "xl/_rels/workbook.xml.rels" ||
                        name == "xl/styles.xml" || name == "xl/sharedStrings.xml" ||
                        name.startsWith("xl/worksheets/") && name.endsWith(".xml")
                    val output = if (!entry.isDirectory && want) ByteArrayOutputStream() else null
                    while (true) {
                        val read = zip.read(buffer)
                        if (read < 0) break
                        expanded += read
                        require(expanded <= XML_LIMIT) { "Excel 工作簿展开后过大，请分批导入" }
                        output?.write(buffer, 0, read)
                    }
                    if (output != null) files[name] = output.toByteArray()
                }
            }
            return files
        }

        private fun readBook(xml: ByteArray): Pair<List<SheetReference>, Boolean> {
            val sheets = mutableListOf<SheetReference>()
            var date1904 = false
            parseXml(xml, object : WorkbookXmlHandler() {
                override fun startElement(uri: String, local: String, name: String, attributes: Attributes) {
                    when (element(local, name)) {
                        "workbookPr" -> date1904 = attributes.getValue("date1904").let { it == "1" || it == "true" }
                        "sheet" -> {
                            val sheetName = attributes.getValue("name") ?: return
                            val id = attributes.getValue("r:id") ?: (0 until attributes.length)
                                .firstOrNull { attributes.getLocalName(it) == "id" }?.let(attributes::getValue) ?: return
                            sheets.add(SheetReference(sheetName, id, attributes.getValue("state").let { it == "hidden" || it == "veryHidden" }))
                        }
                    }
                }
            })
            return sheets to date1904
        }

        private fun readRelationships(xml: ByteArray): Map<String, String> {
            val paths = mutableMapOf<String, String>()
            parseXml(xml, object : WorkbookXmlHandler() {
                override fun startElement(uri: String, local: String, name: String, attributes: Attributes) {
                    if (element(local, name) != "Relationship") return
                    if (attributes.getValue("TargetMode").equals("External", true)) return
                    if (!attributes.getValue("Type").orEmpty().endsWith("/worksheet")) return
                    val id = attributes.getValue("Id") ?: return
                    val target = attributes.getValue("Target") ?: return
                    val resolved = runCatching { URI("xl/workbook.xml").resolve(target).normalize() }.getOrNull() ?: return
                    val path = resolved.path?.removePrefix("/") ?: return
                    if (!resolved.isAbsolute && resolved.authority == null && path.startsWith("xl/worksheets/")) paths[id] = path
                }
            })
            return paths
        }

        private fun readSharedStrings(xml: ByteArray): List<String> {
            val strings = mutableListOf<String>()
            parseXml(xml, object : WorkbookXmlHandler() {
                private val value = StringBuilder()
                private var collecting = false
                private var phonetic = false
                override fun startElement(uri: String, local: String, name: String, attributes: Attributes) {
                    when (element(local, name)) {
                        "si" -> value.clear()
                        "rPh" -> phonetic = true
                        "t" -> collecting = !phonetic
                    }
                }
                override fun characters(ch: CharArray, start: Int, length: Int) {
                    if (collecting) value.append(ch, start, length)
                }
                override fun endElement(uri: String, local: String, name: String) {
                    when (element(local, name)) {
                        "si" -> strings.add(value.toString())
                        "rPh" -> phonetic = false
                        "t" -> collecting = false
                    }
                }
            })
            return strings
        }

        private fun readStyles(xml: ByteArray): List<CellKind> {
            val formats = mutableMapOf<Int, String>()
            val styles = mutableListOf<Int>()
            parseXml(xml, object : WorkbookXmlHandler() {
                private var readingCellFormats = false
                override fun startElement(uri: String, local: String, name: String, attributes: Attributes) {
                    when (element(local, name)) {
                        "numFmt" -> attributes.getValue("numFmtId")?.toIntOrNull()?.let { id ->
                            formats[id] = attributes.getValue("formatCode").orEmpty()
                        }
                        "cellXfs" -> readingCellFormats = true
                        "xf" -> if (readingCellFormats) styles.add(attributes.getValue("numFmtId")?.toIntOrNull() ?: 0)
                    }
                }
                override fun endElement(uri: String, local: String, name: String) {
                    if (element(local, name) == "cellXfs") readingCellFormats = false
                }
            })
            return styles.map { id ->
                formats[id]?.let(::classifyFormat) ?: when (id) {
                    14, 15, 16, 17, in 27..36, in 50..58 -> CellKind.DATE
                    18, 19, 20, 21, in 45..47 -> CellKind.TIME
                    22 -> CellKind.DATE_TIME
                    else -> CellKind.TEXT
                }
            }
        }

        private fun classifyFormat(format: String): CellKind {
            val code = format.lowercase(Locale.ROOT).replace(customFormatLiterals, "")
            val visible = code.replace(bracketedFormat, "")
            val date = 'y' in visible || 'd' in visible
            val time = 'h' in visible || 's' in visible || "[h]" in code || "[m]" in code || "[s]" in code
            return when {
                date && time -> CellKind.DATE_TIME
                date -> CellKind.DATE
                time -> CellKind.TIME
                else -> CellKind.TEXT
            }
        }

        private fun columnOf(reference: String): Int {
            var column = 0
            for (letter in reference) {
                if (letter !in 'A'..'Z') break
                column = 26 * column + (letter - 'A' + 1)
                if (column > 64) return 64
            }
            return (column - 1).coerceAtLeast(0)
        }
    }
}

private fun element(localName: String, name: String) = localName.ifEmpty { name.substringAfter(':') }

private abstract class WorkbookXmlHandler : DefaultHandler2() {
    override fun startDTD(name: String?, publicId: String?, systemId: String?) {
        throw SAXException("Excel 工作簿包含不支持的 XML 声明")
    }
}

private fun parseXml(xml: ByteArray, handler: WorkbookXmlHandler) {
    val reader = SAXParserFactory.newInstance().apply { isNamespaceAware = true }.newSAXParser().xmlReader
    reader.contentHandler = handler
    reader.setProperty("http://xml.org/sax/properties/lexical-handler", handler)
    reader.setEntityResolver { _, _ -> throw SAXException("Excel 工作簿包含外部 XML 引用") }
    reader.parse(InputSource(ByteArrayInputStream(xml)))
}
