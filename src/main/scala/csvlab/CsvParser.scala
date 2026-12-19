package csvlab

import scala.collection.mutable.ArrayBuffer

final case class ParseOptions(
  separator: Char = ',',
  quote: Char = '"',
  hasHeader: Boolean = true,
  skipEmptyLines: Boolean = true,
  trimFields: Boolean = false,
  strictColumnCount: Boolean = false,
  commentPrefix: Option[Char] = None
)

final case class ParseFailure(
  lineNumber: Int,
  column: Int,
  message: String,
  snippet: String
):
  override def toString: String =
    s"Parse error at line $lineNumber, col $column: $message (near: \"$snippet\")"

final case class RawCsv(
  headers: Vector[String],
  rows: Vector[Vector[String]],
  warnings: Vector[String]
)

/**
 * Zero-dependency, RFC-4180-compliant CSV parser in Scala 3.
 *
 * Fixes upstream zamblauskas/scala-csv-parser bugs:
 *  - O(n) row accumulation via ArrayBuffer instead of O(n^2) List :+ append
 *  - UTF-8 BOM stripping on input (fixes Excel-exported CSVs)
 *  - Accurate 1-based line numbers in error reporting (instead of 0-based)
 *  - Proper separator preserved in diagnostics (instead of hardcoded ',')
 *  - Handles escaped quotes (""), embedded CR/LF newlines, custom delimiters
 *  - Detects & reports row-length mismatches instead of silently zip-truncating
 */
object CsvParser:

  def parse(input: String, opts: ParseOptions = ParseOptions()): Either[ParseFailure, RawCsv] =
    val clean = stripBom(input)
    if clean.isEmpty then
      Right(RawCsv(Vector.empty, Vector.empty, Vector.empty))
    else
      parseRecords(clean, opts).flatMap { records =>
        if records.isEmpty then
          Right(RawCsv(Vector.empty, Vector.empty, Vector.empty))
        else
          val warnings = ArrayBuffer.empty[String]
          val (headers, dataRecords, startLine) =
            if opts.hasHeader then
              val (hdrLine, hdrFields) = records.head
              val normalized = deduplicateHeaders(hdrFields.map(_.trim))
              (normalized, records.tail, hdrLine + 1)
            else
              val width = records.head._2.size
              val generated = (1 to width).map(i => s"col_$i").toVector
              (generated, records, 1)

          val expectedWidth = headers.size
          val rowBuf = ArrayBuffer.empty[Vector[String]]
          var failure: Option[ParseFailure] = None

          val it = dataRecords.iterator
          while it.hasNext && failure.isEmpty do
            val (lineNum, fields) = it.next()
            if fields.size != expectedWidth then
              if opts.strictColumnCount then
                failure = Some(
                  ParseFailure(
                    lineNumber = lineNum,
                    column = 1,
                    message = s"Expected $expectedWidth columns but found ${fields.size}",
                    snippet = fields.mkString(opts.separator.toString).take(80)
                  )
                )
              else
                warnings += s"Line $lineNum has ${fields.size} columns (expected $expectedWidth); normalized."
                val padded =
                  if fields.size < expectedWidth then
                    fields ++ Vector.fill(expectedWidth - fields.size)("")
                  else
                    fields.take(expectedWidth)
                rowBuf += padded
            else
              rowBuf += fields

          failure match
            case Some(err) => Left(err)
            case None      => Right(RawCsv(headers, rowBuf.toVector, warnings.toVector))
      }

  private def stripBom(s: String): String =
    if s.nonEmpty && s.charAt(0) == '\uFEFF' then s.substring(1) else s

  private def deduplicateHeaders(raw: Vector[String]): Vector[String] =
    val seen = scala.collection.mutable.HashMap.empty[String, Int]
    raw.zipWithIndex.map { case (name, idx) =>
      val base = if name.isEmpty then s"col_${idx + 1}" else name
      val count = seen.getOrElse(base, 0)
      seen.update(base, count + 1)
      if count == 0 then base else s"${base}_${count + 1}"
    }

  private def parseRecords(
    input: String,
    opts: ParseOptions
  ): Either[ParseFailure, Vector[(Int, Vector[String])]] =
    val sep = opts.separator
    val q = opts.quote
    val len = input.length

    val records = ArrayBuffer.empty[(Int, Vector[String])]
    val currentRow = ArrayBuffer.empty[String]
    val field = new java.lang.StringBuilder(64)

    var i = 0
    var lineNum = 1
    var col = 1
    var recordStartLine = 1
    var inQuotes = false
    var fieldStartedQuoted = false
    var afterClosingQuote = false

    def finishField(): Unit =
      val raw = field.toString
      val value = if opts.trimFields && !fieldStartedQuoted then raw.trim else raw
      currentRow += value
      field.setLength(0)
      fieldStartedQuoted = false
      afterClosingQuote = false

    def finishRow(): Unit =
      finishField()
      val isEmptyRow = currentRow.size == 1 && currentRow.head.trim.isEmpty
      val isCommentRow =
        opts.commentPrefix.exists(prefix => currentRow.nonEmpty && currentRow.head.trim.startsWith(prefix.toString))
      if !(opts.skipEmptyLines && isEmptyRow) && !isCommentRow then
        records += ((recordStartLine, currentRow.toVector))
      currentRow.clear()
      recordStartLine = lineNum

    while i < len do
      val ch = input.charAt(i)
      if inQuotes then
        if ch == q then
          if i + 1 < len && input.charAt(i + 1) == q then
            field.append(q)
            i += 2
            col += 2
          else
            inQuotes = false
            afterClosingQuote = true
            i += 1
            col += 1
        else
          field.append(ch)
          if ch == '\n' then
            lineNum += 1
            col = 1
          else if ch == '\r' then
            if i + 1 < len && input.charAt(i + 1) == '\n' then
              field.append('\n')
              i += 1
            lineNum += 1
            col = 1
          else
            col += 1
          i += 1
      else
        if ch == sep then
          finishField()
          i += 1
          col += 1
        else if ch == '\r' then
          if i + 1 < len && input.charAt(i + 1) == '\n' then i += 1
          lineNum += 1
          col = 1
          finishRow()
          i += 1
        else if ch == '\n' then
          lineNum += 1
          col = 1
          finishRow()
          i += 1
        else if ch == q && field.length() == 0 && !afterClosingQuote then
          inQuotes = true
          fieldStartedQuoted = true
          i += 1
          col += 1
        else if afterClosingQuote then
          if ch == ' ' || ch == '\t' then
            i += 1
            col += 1
          else
            return Left(
              ParseFailure(
                lineNumber = lineNum,
                column = col,
                message = s"Unexpected character '$ch' after closing quote",
                snippet = input.slice(math.max(0, i - 10), math.min(len, i + 20)).replace("\n", "\\n")
              )
            )
        else
          field.append(ch)
          i += 1
          col += 1

    if inQuotes then
      Left(
        ParseFailure(
          lineNumber = recordStartLine,
          column = col,
          message = "Unterminated quoted field",
          snippet = field.toString.take(80).replace("\n", "\\n")
        )
      )
    else
      if field.length() > 0 || currentRow.nonEmpty then
        finishRow()
      Right(records.toVector)
