package csvlab

object CsvExporter:

  def toCsv(headers: Vector[String], rows: Vector[Vector[String]], sep: Char = ','): String =
    val sb = new java.lang.StringBuilder()
    sb.append(headers.map(h => escapeField(h, sep)).mkString(sep.toString)).append('\n')
    rows.foreach { row =>
      sb.append(row.map(f => escapeField(f, sep)).mkString(sep.toString)).append('\n')
    }
    sb.toString

  def toTsv(headers: Vector[String], rows: Vector[Vector[String]]): String =
    toCsv(headers, rows, '\t')

  def toJson(headers: Vector[String], rows: Vector[Vector[String]]): String =
    val sb = new java.lang.StringBuilder("[\n")
    rows.zipWithIndex.foreach { case (row, rIdx) =>
      sb.append("  {")
      headers.zipWithIndex.foreach { case (h, cIdx) =>
        val v = if cIdx < row.size then row(cIdx) else ""
        sb.append('"').append(escapeJson(h)).append("\": ")
        sb.append('"').append(escapeJson(v)).append('"')
        if cIdx + 1 < headers.size then sb.append(", ")
      }
      sb.append("}")
      if rIdx + 1 < rows.size then sb.append(',')
      sb.append('\n')
    }
    sb.append(']')
    sb.toString

  def toMarkdown(headers: Vector[String], rows: Vector[Vector[String]]): String =
    val sb = new java.lang.StringBuilder()
    sb.append("| ").append(headers.mkString(" | ")).append(" |\n")
    sb.append("| ").append(headers.map(_ => "---").mkString(" | ")).append(" |\n")
    rows.foreach { row =>
      val cells = headers.indices.map(i => (if i < row.size then row(i) else "").replace("|", "\\|"))
      sb.append("| ").append(cells.mkString(" | ")).append(" |\n")
    }
    sb.toString

  def toSql(tableName: String, headers: Vector[String], rows: Vector[Vector[String]]): String =
    val safeTable = tableName.replaceAll("[^a-zA-Z0-9_]", "_")
    val colList = headers.map(h => s"\"${h.replace("\"", "\"\"")}\"").mkString(", ")
    rows.map { row =>
      val vals = headers.indices.map { i =>
        val v = if i < row.size then row(i) else ""
        if v.isEmpty then "NULL"
        else s"'${v.replace("'", "''")}'"
      }.mkString(", ")
      s"INSERT INTO $safeTable ($colList) VALUES ($vals);"
    }.mkString("\n")

  def escapeField(field: String, sep: Char): String =
    if field.contains(sep) || field.contains('"') || field.contains('\n') || field.contains('\r') then
      "\"" + field.replace("\"", "\"\"") + "\""
    else field

  def escapeJson(s: String): String =
    val sb = new java.lang.StringBuilder(s.length + 4)
    var i = 0
    while i < s.length do
      s.charAt(i) match
        case '"'  => sb.append("\\\"")
        case '\\' => sb.append("\\\\")
        case '\n' => sb.append("\\n")
        case '\r' => sb.append("\\r")
        case '\t' => sb.append("\\t")
        case c if c < 32 => sb.append(f"\\u${c.toInt}%04x")
        case c    => sb.append(c)
      i += 1
    sb.toString
