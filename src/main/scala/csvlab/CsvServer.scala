package csvlab

import com.sun.net.httpserver.{HttpExchange, HttpServer}
import java.io.{ByteArrayOutputStream, InputStream}
import java.net.InetSocketAddress
import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path, Paths}
import java.time.Instant
import java.util.concurrent.Executors
import scala.collection.concurrent.TrieMap
import scala.collection.mutable.ArrayBuffer
import scala.util.Try

final case class HistoryEntry(datasetId: String, sql: String, matchedRows: Int, elapsedMs: Double, timestamp: String)

object CsvServer:
  private val datasets = TrieMap.empty[String, CsvDataset]
  private val history  = ArrayBuffer.empty[HistoryEntry]
  private val historyPath: Path = Paths.get(System.getProperty("user.home"), ".csvlab", "history.json")

  def start(port: Int = 8765): Unit =
    SampleData.loadAll().foreach(ds => datasets.put(ds.id, ds))
    loadHistory()

    val server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 0)
    server.setExecutor(Executors.newFixedThreadPool(8))

    server.createContext("/api/health", handle(ex => sendJson(ex, 200, s"""{"status":"ok","version":"0.1.0","datasets":${datasets.size}}""")))
    server.createContext("/api/datasets", handle(handleDatasets))
    server.createContext("/api/query", handle(handleQuery))
    server.createContext("/api/export", handle(handleExport))
    server.createContext("/api/history", handle(handleHistory))
    server.createContext("/", handle(handleStatic))

    server.start()
    println(s"CsvLab v0.1.0 running at http://127.0.0.1:$port")
    println(s"Loaded ${datasets.size} demo datasets. Press Ctrl+C to stop.")

    val latch = new java.util.concurrent.CountDownLatch(1)
    Runtime.getRuntime.addShutdownHook(new Thread(() => {
      server.stop(0)
      latch.countDown()
    }))
    latch.await()

  private def handle(fn: HttpExchange => Unit): com.sun.net.httpserver.HttpHandler =
    new com.sun.net.httpserver.HttpHandler:
      override def handle(ex: HttpExchange): Unit =
        try
          fn(ex)
        catch
          case e: Exception =>
            sendJson(ex, 500, s"""{"error":"${CsvExporter.escapeJson(Option(e.getMessage).getOrElse("Internal server error"))}"}""")

  private def handleDatasets(ex: HttpExchange): Unit =
    val path = ex.getRequestURI.getPath
    val method = ex.getRequestMethod

    if path == "/api/datasets" && method == "GET" then
      val items = datasets.values.toVector.sortBy(_.id).map { ds =>
        s"""{"id":"${esc(ds.id)}","name":"${esc(ds.name)}","rows":${ds.rowCount},"cols":${ds.colCount},"separator":"${esc(ds.separator.toString)}"}"""
      }.mkString(",")
      sendJson(ex, 200, s"""{"datasets":[$items]}""")
    else if path == "/api/datasets" && method == "POST" then
      val body = readBody(ex)
      val name = extractJsonString(body, "name").filter(_.nonEmpty).getOrElse("Untitled Dataset")
      val csv = extractJsonString(body, "csv").getOrElse("")
      val sepStr = extractJsonString(body, "separator").getOrElse(",")
      val sep = if sepStr == "\\t" then '\t' else if sepStr.nonEmpty then sepStr.charAt(0) else ','
      val hasHeader = extractJsonBool(body, "hasHeader").getOrElse(true)

      if csv.trim.isEmpty then
        sendJson(ex, 400, """{"error":"CSV content cannot be empty."}""")
      else
        CsvParser.parse(csv, ParseOptions(separator = sep, hasHeader = hasHeader)) match
          case Left(err) =>
            sendJson(ex, 400, s"""{"error":"${esc(err.toString)}"}""")
          case Right(raw) =>
            val id = name.toLowerCase.replaceAll("[^a-z0-9]+", "-").stripPrefix("-").stripSuffix("-") + "-" + (System.currentTimeMillis() % 10000)
            val ds = CsvDataset(id, name, raw.headers, raw.rows, sep, raw.warnings)
            datasets.put(id, ds)
            sendJson(ex, 201, datasetSummaryJson(ds, 1, 100))
    else if path.startsWith("/api/datasets/") && method == "GET" then
      val id = path.stripPrefix("/api/datasets/").trim
      datasets.get(id) match
        case None => sendJson(ex, 404, s"""{"error":"Dataset '$id' not found."}""")
        case Some(ds) =>
          val query = parseQueryParams(ex.getRequestURI.getRawQuery)
          val page = query.get("page").flatMap(s => Try(s.toInt).toOption).getOrElse(1).max(1)
          val pageSize = query.get("pageSize").flatMap(s => Try(s.toInt).toOption).getOrElse(100).max(1).min(500)
          sendJson(ex, 200, datasetSummaryJson(ds, page, pageSize))
    else if path.startsWith("/api/datasets/") && method == "DELETE" then
      val id = path.stripPrefix("/api/datasets/").trim
      datasets.remove(id) match
        case None => sendJson(ex, 404, s"""{"error":"Dataset '$id' not found."}""")
        case Some(_) => sendJson(ex, 200, s"""{"deleted":"${esc(id)}"}""")
    else
      sendJson(ex, 405, """{"error":"Method not allowed."}""")

  private def handleQuery(ex: HttpExchange): Unit =
    if ex.getRequestMethod != "POST" then
      sendJson(ex, 405, """{"error":"Use POST for /api/query."}""")
    else
      val body = readBody(ex)
      val dsId = extractJsonString(body, "datasetId").getOrElse("")
      val sql = extractJsonString(body, "sql").getOrElse("")
      datasets.get(dsId) match
        case None => sendJson(ex, 404, s"""{"error":"Dataset '${esc(dsId)}' not found."}""")
        case Some(ds) =>
          QueryEngine.execute(ds, sql) match
            case Left(err) => sendJson(ex, 400, s"""{"error":"${esc(err)}"}""")
            case Right(res) =>
              recordHistory(HistoryEntry(dsId, res.sql, res.matchedRows, res.elapsedMs, Instant.now().toString))
              val hdrs = res.headers.map(h => s""""${esc(h)}"""").mkString(",")
              val rows = res.rows.map(r => "[" + r.map(c => s""""${esc(c)}"""").mkString(",") + "]").mkString(",")
              sendJson(ex, 200, f"""{"headers":[$hdrs],"rows":[$rows],"matchedRows":${res.matchedRows},"returnedRows":${res.rows.size},"elapsedMs":${res.elapsedMs}%.3f}""")

  private def handleExport(ex: HttpExchange): Unit =
    if ex.getRequestMethod != "POST" then
      sendJson(ex, 405, """{"error":"Use POST for /api/export."}""")
    else
      val body = readBody(ex)
      val dsId = extractJsonString(body, "datasetId").getOrElse("")
      val sql = extractJsonString(body, "sql").getOrElse("SELECT *")
      val format = extractJsonString(body, "format").getOrElse("csv").toLowerCase
      datasets.get(dsId) match
        case None => sendJson(ex, 404, s"""{"error":"Dataset '${esc(dsId)}' not found."}""")
        case Some(ds) =>
          QueryEngine.execute(ds, sql) match
            case Left(err) => sendJson(ex, 400, s"""{"error":"${esc(err)}"}""")
            case Right(res) =>
              val (content, ext, mime) = format match
                case "tsv"      => (CsvExporter.toTsv(res.headers, res.rows), "tsv", "text/tab-separated-values")
                case "json"     => (CsvExporter.toJson(res.headers, res.rows), "json", "application/json")
                case "markdown" => (CsvExporter.toMarkdown(res.headers, res.rows), "md", "text/markdown")
                case "sql"      => (CsvExporter.toSql(ds.name, res.headers, res.rows), "sql", "application/sql")
                case _          => (CsvExporter.toCsv(res.headers, res.rows), "csv", "text/csv")
              sendJson(ex, 200, s"""{"format":"$format","ext":"$ext","mime":"$mime","content":"${esc(content)}"}""")

  private def handleHistory(ex: HttpExchange): Unit =
    history.synchronized {
      val items = history.reverseIterator.take(30).map { h =>
        f"""{"datasetId":"${esc(h.datasetId)}","sql":"${esc(h.sql)}","matchedRows":${h.matchedRows},"elapsedMs":${h.elapsedMs}%.3f,"timestamp":"${esc(h.timestamp)}"}"""
      }.mkString(",")
      sendJson(ex, 200, s"""{"history":[$items]}""")
    }

  private def handleStatic(ex: HttpExchange): Unit =
    val rawPath = ex.getRequestURI.getPath
    val resPath = if rawPath == "/" || rawPath.isEmpty then "/web/index.html" else s"/web$rawPath"
    Option(getClass.getResourceAsStream(resPath)) match
      case None =>
        sendText(ex, 404, "text/plain", s"Not found: $rawPath")
      case Some(is) =>
        val bytes = readAllBytes(is)
        is.close()
        val mime =
          if resPath.endsWith(".html") then "text/html; charset=utf-8"
          else if resPath.endsWith(".css") then "text/css; charset=utf-8"
          else if resPath.endsWith(".js") then "application/javascript; charset=utf-8"
          else if resPath.endsWith(".svg") then "image/svg+xml"
          else "application/octet-stream"
        ex.getResponseHeaders.set("Content-Type", mime)
        ex.sendResponseHeaders(200, bytes.length)
        val out = ex.getResponseBody
        out.write(bytes)
        out.close()

  private def datasetSummaryJson(ds: CsvDataset, page: Int, pageSize: Int): String =
    val types = ds.columnTypes.map(t => s""""${t.toString.stripSuffix("Type").toLowerCase}"""").mkString(",")
    val hdrs = ds.headers.map(h => s""""${esc(h)}"""").mkString(",")
    val offset = (page - 1) * pageSize
    val slice = ds.rows.slice(offset, offset + pageSize)
    val rowsJson = slice.map(r => "[" + r.map(c => s""""${esc(c)}"""").mkString(",") + "]").mkString(",")
    val statsJson = ds.profileAll.map { s =>
      val meanStr = s.mean.map(v => f"$v%.2f").getOrElse("null")
      val sdStr = s.stdDev.map(v => f"$v%.2f").getOrElse("null")
      val minStr = s.min.map(v => s""""${esc(v)}"""").getOrElse("null")
      val maxStr = s.max.map(v => s""""${esc(v)}"""").getOrElse("null")
      val hist = s.histogram.map(b => s"""{"label":"${esc(b.label)}","count":${b.count}}""").mkString(",")
      s"""{"name":"${esc(s.name)}","type":"${s.colType.toString.stripSuffix("Type").toLowerCase}","total":${s.totalCount},"nulls":${s.nullCount},"unique":${s.uniqueCount},"min":$minStr,"max":$maxStr,"mean":$meanStr,"stdDev":$sdStr,"histogram":[$hist]}"""
    }.mkString(",")
    val warns = ds.warnings.map(w => s""""${esc(w)}"""").mkString(",")
    s"""{"id":"${esc(ds.id)}","name":"${esc(ds.name)}","rowCount":${ds.rowCount},"colCount":${ds.colCount},"page":$page,"pageSize":$pageSize,"headers":[$hdrs],"types":[$types],"rows":[$rowsJson],"stats":[$statsJson],"warnings":[$warns]}"""

  private def recordHistory(entry: HistoryEntry): Unit =
    history.synchronized {
      history += entry
      if history.size > 100 then history.remove(0, history.size - 100)
      Try {
        Files.createDirectories(historyPath.getParent)
        val json = history.map { h =>
          f"""{"datasetId":"${esc(h.datasetId)}","sql":"${esc(h.sql)}","matchedRows":${h.matchedRows},"elapsedMs":${h.elapsedMs}%.3f,"timestamp":"${esc(h.timestamp)}"}"""
        }.mkString("[", ",", "]")
        Files.writeString(historyPath, json, StandardCharsets.UTF_8)
      }
    }

  private def loadHistory(): Unit =
    if Files.exists(historyPath) then
      Try {
        val raw = Files.readString(historyPath, StandardCharsets.UTF_8)
        // Best-effort lightweight parse for persisted history entries
        val objRegex = """\{[^{}]*\}""".r
        objRegex.findAllIn(raw).foreach { obj =>
          for
            dsId <- extractJsonString(obj, "datasetId")
            sql  <- extractJsonString(obj, "sql")
            ts   <- extractJsonString(obj, "timestamp")
          yield
            history += HistoryEntry(dsId, sql, 0, 0.0, ts)
        }
      }

  private def sendJson(ex: HttpExchange, status: Int, json: String): Unit =
    sendText(ex, status, "application/json; charset=utf-8", json)

  private def sendText(ex: HttpExchange, status: Int, contentType: String, body: String): Unit =
    val bytes = body.getBytes(StandardCharsets.UTF_8)
    ex.getResponseHeaders.set("Content-Type", contentType)
    ex.getResponseHeaders.set("Access-Control-Allow-Origin", "*")
    ex.sendResponseHeaders(status, bytes.length)
    val out = ex.getResponseBody
    out.write(bytes)
    out.close()

  private def readBody(ex: HttpExchange): String =
    val is = ex.getRequestBody
    val str = new String(readAllBytes(is), StandardCharsets.UTF_8)
    is.close()
    str

  private def readAllBytes(is: InputStream): Array[Byte] =
    val baos = new ByteArrayOutputStream()
    val buf = new Array[Byte](8192)
    var n = is.read(buf)
    while n != -1 do
      baos.write(buf, 0, n)
      n = is.read(buf)
    baos.toByteArray

  private def parseQueryParams(raw: String): Map[String, String] =
    Option(raw).getOrElse("").split("&").filter(_.contains("=")).map { kv =>
      val idx = kv.indexOf('=')
      kv.substring(0, idx) -> java.net.URLDecoder.decode(kv.substring(idx + 1), StandardCharsets.UTF_8)
    }.toMap

  private def esc(s: String): String = CsvExporter.escapeJson(s)

  private def extractJsonString(json: String, key: String): Option[String] =
    val pat = (""""""" + java.util.regex.Pattern.quote(key) + """"\s*:\s*"((?:\\.|[^"\\])*)"""").r
    pat.findFirstMatchIn(json).map { m =>
      m.group(1)
        .replace("\\n", "\n")
        .replace("\\r", "\r")
        .replace("\\t", "\t")
        .replace("\\\"", "\"")
        .replace("\\\\", "\\")
    }

  private def extractJsonBool(json: String, key: String): Option[Boolean] =
    val pat = (""""""" + java.util.regex.Pattern.quote(key) + """"\s*:\s*(true|false)""").r
    pat.findFirstMatchIn(json).map(_.group(1) == "true")
