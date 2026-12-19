package csvlab

import scala.util.Try

enum ColumnType:
  case IntType, DoubleType, BooleanType, StringType

final case class HistogramBin(label: String, count: Int)

final case class ColumnStats(
  name: String,
  colType: ColumnType,
  totalCount: Int,
  nullCount: Int,
  uniqueCount: Int,
  min: Option[String],
  max: Option[String],
  mean: Option[Double],
  stdDev: Option[Double],
  topValues: Vector[(String, Int)],
  histogram: Vector[HistogramBin]
)

final case class CsvDataset(
  id: String,
  name: String,
  headers: Vector[String],
  rows: Vector[Vector[String]],
  separator: Char = ',',
  warnings: Vector[String] = Vector.empty
):
  def rowCount: Int = rows.size
  def colCount: Int = headers.size

  def columnIndex(name: String): Int =
    headers.indexWhere(_.equalsIgnoreCase(name))

  def inferType(colIdx: Int): ColumnType =
    val sample = rows.iterator.map(r => if colIdx < r.size then r(colIdx).trim else "").filter(_.nonEmpty).take(500).toVector
    if sample.isEmpty then ColumnType.StringType
    else if sample.forall(s => s.equalsIgnoreCase("true") || s.equalsIgnoreCase("false")) then ColumnType.BooleanType
    else if sample.forall(s => Try(s.toLong).isSuccess) then ColumnType.IntType
    else if sample.forall(s => Try(s.toDouble).isSuccess) then ColumnType.DoubleType
    else ColumnType.StringType

  def columnTypes: Vector[ColumnType] =
    headers.indices.map(inferType).toVector

  def profileColumn(colIdx: Int): ColumnStats =
    val colName = headers(colIdx)
    val cType = inferType(colIdx)
    val values = rows.map(r => if colIdx < r.size then r(colIdx).trim else "")
    val nonEmpty = values.filter(_.nonEmpty)
    val nullCount = values.size - nonEmpty.size
    val freq = nonEmpty.groupBy(identity).view.mapValues(_.size).toVector.sortBy(-_._2)
    val uniqueCount = freq.size
    val topValues = freq.take(6)

    cType match
      case ColumnType.IntType | ColumnType.DoubleType =>
        val nums = nonEmpty.flatMap(s => Try(s.toDouble).toOption).sorted
        if nums.isEmpty then
          ColumnStats(colName, cType, values.size, nullCount, uniqueCount, None, None, None, None, topValues, Vector.empty)
        else
          val minV = nums.head
          val maxV = nums.last
          val mean = nums.sum / nums.size
          val variance = nums.map(x => (x - mean) * (x - mean)).sum / nums.size
          val stdDev = math.sqrt(variance)
          val bins = buildNumericHistogram(nums, minV, maxV, 8)
          val fmt = (d: Double) => if cType == ColumnType.IntType && d == d.toLong.toDouble then d.toLong.toString else f"$d%.2f"
          ColumnStats(colName, cType, values.size, nullCount, uniqueCount, Some(fmt(minV)), Some(fmt(maxV)), Some(mean), Some(stdDev), topValues, bins)
      case _ =>
        val sorted = nonEmpty.sorted
        val minOpt = sorted.headOption
        val maxOpt = sorted.lastOption
        val bins = topValues.map { case (k, v) => HistogramBin(k.take(18), v) }
        ColumnStats(colName, cType, values.size, nullCount, uniqueCount, minOpt, maxOpt, None, None, topValues, bins)

  def profileAll: Vector[ColumnStats] =
    headers.indices.map(profileColumn).toVector

  private def buildNumericHistogram(sorted: Vector[Double], minV: Double, maxV: Double, bucketCount: Int): Vector[HistogramBin] =
    if minV == maxV then
      Vector(HistogramBin(f"$minV%.1f", sorted.size))
    else
      val width = (maxV - minV) / bucketCount
      val counts = Array.fill(bucketCount)(0)
      sorted.foreach { v =>
        val idx = math.min(bucketCount - 1, ((v - minV) / width).toInt)
        counts(idx) += 1
      }
      counts.indices.map { i =>
        val lo = minV + i * width
        val hi = lo + width
        HistogramBin(f"$lo%.1f–$hi%.1f", counts(i))
      }.toVector

final case class QueryResult(
  headers: Vector[String],
  rows: Vector[Vector[String]],
  matchedRows: Int,
  elapsedMs: Double,
  sql: String
)

/**
 * Lightweight SQL-like query engine over CsvDataset.
 * Supports:
 *   SELECT col1, col2 | * | COUNT(*), SUM(col), AVG(col), MIN(col), MAX(col)
 *   [FROM dataset]
 *   [WHERE col = 'val' | col != 'val' | col > n | col >= n | col < n | col <= n | col LIKE '%pat%']
 *   [GROUP BY col]
 *   [ORDER BY col [ASC|DESC]]
 *   [LIMIT n]
 */
object QueryEngine:
  private val WhereRegex = """(?i)^([a-zA-Z0-9_]+)\s*(=|!=|<>|>=|<=|>|<|LIKE)\s*(.+)$""".r
  private val AggRegex   = """(?i)^(COUNT|SUM|AVG|MIN|MAX)\(\s*(\*|[a-zA-Z0-9_]+)\s*\)(?:\s+AS\s+([a-zA-Z0-9_]+))?$""".r

  def execute(dataset: CsvDataset, rawSql: String): Either[String, QueryResult] =
    val t0 = System.nanoTime()
    val sql = rawSql.trim.stripSuffix(";").trim
    if sql.isEmpty then return Left("Query cannot be empty. Example: SELECT * FROM data LIMIT 20")

    val upper = sql.toUpperCase
    if !upper.startsWith("SELECT ") then
      return Left("Only SELECT queries are supported. Example: SELECT * LIMIT 25")

    val selectPart = extractClause(sql, "SELECT", List("FROM", "WHERE", "GROUP BY", "ORDER BY", "LIMIT")).getOrElse("").trim
    val wherePart  = extractClause(sql, "WHERE", List("GROUP BY", "ORDER BY", "LIMIT")).map(_.trim)
    val groupPart  = extractClause(sql, "GROUP BY", List("ORDER BY", "LIMIT")).map(_.trim)
    val orderPart  = extractClause(sql, "ORDER BY", List("LIMIT")).map(_.trim)
    val limitPart  = extractClause(sql, "LIMIT", Nil).map(_.trim)

    val filteredRows = wherePart match
      case None => Right(dataset.rows)
      case Some(cond) => applyWhere(dataset, cond)

    filteredRows.flatMap { rows =>
      val workingDs = dataset.copy(rows = rows)
      val projected =
        if groupPart.isDefined || hasAggregates(selectPart) then
          applyGroupAndAgg(workingDs, selectPart, groupPart)
        else
          applySelect(workingDs, selectPart)

      projected.flatMap { case (outHeaders, outRows) =>
        val ordered = orderPart match
          case None => Right(outRows)
          case Some(o) => applyOrderBy(outHeaders, outRows, o)

        ordered.flatMap { ordRows =>
          val limited = limitPart match
            case None => Right(ordRows)
            case Some(l) =>
              Try(l.toInt).toEither.left.map(_ => s"Invalid LIMIT value: '$l'. Expected a positive integer.").flatMap { n =>
                if n < 0 then Left("LIMIT must be >= 0.")
                else Right(ordRows.take(n))
              }
          limited.map { finalRows =>
            val elapsedMs = (System.nanoTime() - t0) / 1e6
            QueryResult(outHeaders, finalRows, rows.size, elapsedMs, sql)
          }
        }
      }
    }

  private def hasAggregates(selectPart: String): Boolean =
    splitTopLevel(selectPart, ',').exists(p => AggRegex.matches(p.trim))

  private def applySelect(ds: CsvDataset, selectPart: String): Either[String, (Vector[String], Vector[Vector[String]])] =
    if selectPart == "*" then Right((ds.headers, ds.rows))
    else
      val cols = splitTopLevel(selectPart, ',').map(_.trim).filter(_.nonEmpty)
      if cols.isEmpty then Left("SELECT list cannot be empty.")
      else
        val indices = cols.map { c =>
          val clean = c.split("(?i)\\s+AS\\s+")(0).trim
          val idx = ds.columnIndex(clean)
          if idx < 0 then Left(s"Unknown column '$clean'. Available columns: ${ds.headers.mkString(", ")}")
          else Right((idx, if c.toUpperCase.contains(" AS ") then c.split("(?i)\\s+AS\\s+")(1).trim else ds.headers(idx)))
        }
        indices.collectFirst { case Left(e) => e } match
          case Some(err) => Left(err)
          case None =>
            val pairs = indices.collect { case Right(p) => p }.toVector
            val hdrs = pairs.map(_._2)
            val rows = ds.rows.map(r => pairs.map { case (i, _) => if i < r.size then r(i) else "" })
            Right((hdrs, rows))

  private def applyGroupAndAgg(
    ds: CsvDataset,
    selectPart: String,
    groupPart: Option[String]
  ): Either[String, (Vector[String], Vector[Vector[String]])] =
    val groupIdxEither: Either[String, Option[(Int, String)]] = groupPart match
      case None => Right(None)
      case Some(g) =>
        val idx = ds.columnIndex(g)
        if idx < 0 then Left(s"Unknown GROUP BY column '$g'. Available: ${ds.headers.mkString(", ")}")
        else Right(Some((idx, ds.headers(idx))))

    groupIdxEither.flatMap { groupOpt =>
      val exprs = splitTopLevel(selectPart, ',').map(_.trim).filter(_.nonEmpty).toVector
      val groups: Vector[(String, Vector[Vector[String]])] = groupOpt match
        case None => Vector(("__all__", ds.rows))
        case Some((gi, _)) =>
          ds.rows.groupBy(r => if gi < r.size then r(gi) else "").toVector.sortBy(_._1)

      val headers = exprs.map {
        case AggRegex(fn, col, alias) =>
          Option(alias).getOrElse(s"${fn.toUpperCase}($col)")
        case other => other
      }

      val outRows = groups.map { case (gKey, gRows) =>
        exprs.map {
          case AggRegex(fn, col, _) =>
            fn.toUpperCase match
              case "COUNT" =>
                if col == "*" then gRows.size.toString
                else
                  val ci = ds.columnIndex(col)
                  if ci < 0 then "0" else gRows.count(r => ci < r.size && r(ci).trim.nonEmpty).toString
              case "SUM" =>
                val ci = ds.columnIndex(col)
                if ci < 0 then "0"
                else
                  val s = gRows.flatMap(r => if ci < r.size then Try(r(ci).toDouble).toOption else None).sum
                  f"$s%.2f"
              case "AVG" =>
                val ci = ds.columnIndex(col)
                val nums = if ci < 0 then Vector.empty else gRows.flatMap(r => if ci < r.size then Try(r(ci).toDouble).toOption else None)
                if nums.isEmpty then "0" else f"${nums.sum / nums.size}%.2f"
              case "MIN" =>
                val ci = ds.columnIndex(col)
                val nums = if ci < 0 then Vector.empty else gRows.flatMap(r => if ci < r.size then Try(r(ci).toDouble).toOption else None)
                if nums.nonEmpty then f"${nums.min}%.2f" else ""
              case "MAX" =>
                val ci = ds.columnIndex(col)
                val nums = if ci < 0 then Vector.empty else gRows.flatMap(r => if ci < r.size then Try(r(ci).toDouble).toOption else None)
                if nums.nonEmpty then f"${nums.max}%.2f" else ""
          case col =>
            if groupOpt.exists(_._2.equalsIgnoreCase(col)) then gKey
            else gRows.headOption.flatMap(r => Some(ds.columnIndex(col)).filter(_ >= 0).map(i => r(i))).getOrElse("")
        }
      }
      Right((headers, outRows))
    }

  private def applyWhere(ds: CsvDataset, cond: String): Either[String, Vector[Vector[String]]] =
    val parts = cond.split("(?i)\\s+AND\\s+").map(_.trim).filter(_.nonEmpty)
    parts.foldLeft[Either[String, Vector[Vector[String]]]](Right(ds.rows)) { (accEither, part) =>
      accEither.flatMap { currentRows =>
        part match
          case WhereRegex(col, op, rawVal) =>
            val ci = ds.columnIndex(col)
            if ci < 0 then Left(s"Unknown WHERE column '$col'. Available: ${ds.headers.mkString(", ")}")
            else
              val lit = rawVal.trim.stripPrefix("'").stripSuffix("'").stripPrefix("\"").stripSuffix("\"")
              val litNum = Try(lit.toDouble).toOption
              val upperOp = op.toUpperCase
              Right(currentRows.filter { r =>
                val cell = if ci < r.size then r(ci).trim else ""
                val cellNum = Try(cell.toDouble).toOption
                upperOp match
                  case "="    => cell.equalsIgnoreCase(lit) || (cellNum.isDefined && litNum.isDefined && cellNum.get == litNum.get)
                  case "!=" | "<>" => !cell.equalsIgnoreCase(lit)
                  case ">"    => (cellNum, litNum) match { case (Some(a), Some(b)) => a > b; case _ => cell > lit }
                  case ">="   => (cellNum, litNum) match { case (Some(a), Some(b)) => a >= b; case _ => cell >= lit }
                  case "<"    => (cellNum, litNum) match { case (Some(a), Some(b)) => a < b; case _ => cell < lit }
                  case "<="   => (cellNum, litNum) match { case (Some(a), Some(b)) => a <= b; case _ => cell <= lit }
                  case "LIKE" =>
                    val regex = ("^" + java.util.regex.Pattern.quote(lit).replace("%", "\\E.*\\Q").replace("_", "\\E.\\Q") + "$").r
                    regex.findFirstIn(cell).isDefined || cell.toLowerCase.contains(lit.replace("%", "").toLowerCase)
                  case _ => false
              })
          case _ =>
            Left(s"Could not parse WHERE condition: '$part'. Example: WHERE age >= 30")
      }
    }

  private def applyOrderBy(
    headers: Vector[String],
    rows: Vector[Vector[String]],
    orderPart: String
  ): Either[String, Vector[Vector[String]]] =
    val tokens = orderPart.split("\\s+").filter(_.nonEmpty)
    val col = tokens.head
    val desc = tokens.length > 1 && tokens(1).equalsIgnoreCase("DESC")
    val idx = headers.indexWhere(_.equalsIgnoreCase(col))
    if idx < 0 then Left(s"Unknown ORDER BY column '$col'. Available: ${headers.mkString(", ")}")
    else
      val sorted = rows.sortWith { (a, b) =>
        val va = if idx < a.size then a(idx).trim else ""
        val vb = if idx < b.size then b(idx).trim else ""
        val cmp = (Try(va.toDouble).toOption, Try(vb.toDouble).toOption) match
          case (Some(na), Some(nb)) => java.lang.Double.compare(na, nb)
          case _ => va.compareToIgnoreCase(vb)
        if desc then cmp > 0 else cmp < 0
      }
      Right(sorted)

  private def extractClause(sql: String, keyword: String, nextKeywords: List[String]): Option[String] =
    val upper = sql.toUpperCase
    val startIdx = upper.indexOf(keyword)
    if startIdx < 0 then None
    else
      val afterStart = startIdx + keyword.length
      val endIdx = nextKeywords
        .map(k => upper.indexOf(s" $k ", afterStart))
        .filter(_ >= 0)
        .minOption
        .getOrElse(sql.length)
      Some(sql.substring(afterStart, endIdx))

  private def splitTopLevel(s: String, delim: Char): List[String] =
    val buf = scala.collection.mutable.ListBuffer.empty[String]
    val cur = new java.lang.StringBuilder()
    var depth = 0
    s.foreach { ch =>
      if ch == '(' then depth += 1
      else if ch == ')' && depth > 0 then depth -= 1
      if ch == delim && depth == 0 then
        buf += cur.toString
        cur.setLength(0)
      else cur.append(ch)
    }
    if cur.length() > 0 then buf += cur.toString
    buf.toList
