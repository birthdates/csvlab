package csvlab

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Paths}

@main def runCsvLab(args: String*): Unit =
  args.toList match
    case Nil | List("serve") =>
      CsvServer.start(8765)
    case "serve" :: "--port" :: portStr :: Nil =>
      val port = portStr.toIntOption.getOrElse {
        Console.err.println(s"Invalid port: '$portStr'. Using default 8765.")
        8765
      }
      CsvServer.start(port)
    case "query" :: file :: sql :: Nil =>
      val path = Paths.get(file)
      if !Files.exists(path) then
        Console.err.println(s"Error: file not found: $file")
        sys.exit(1)
      val content = Files.readString(path, StandardCharsets.UTF_8)
      CsvParser.parse(content) match
        case Left(err) =>
          Console.err.println(err.toString)
          sys.exit(1)
        case Right(raw) =>
          val ds = CsvDataset(file, path.getFileName.toString, raw.headers, raw.rows)
          QueryEngine.execute(ds, sql) match
            case Left(err) =>
              Console.err.println(s"Query error: $err")
              sys.exit(1)
            case Right(res) =>
              println(CsvExporter.toMarkdown(res.headers, res.rows))
              Console.err.println(f"(${res.rows.size} rows, matched ${res.matchedRows}, ${res.elapsedMs}%.2f ms)")
    case "stats" :: file :: Nil =>
      val path = Paths.get(file)
      if !Files.exists(path) then
        Console.err.println(s"Error: file not found: $file")
        sys.exit(1)
      val content = Files.readString(path, StandardCharsets.UTF_8)
      CsvParser.parse(content) match
        case Left(err) =>
          Console.err.println(err.toString)
          sys.exit(1)
        case Right(raw) =>
          val ds = CsvDataset(file, path.getFileName.toString, raw.headers, raw.rows)
          println(s"Profile for ${ds.name}: ${ds.rowCount} rows x ${ds.colCount} columns")
          println("-" * 72)
          ds.profileAll.foreach { s =>
            val numInfo = s.mean.map(m => f" | mean=$m%.2f sd=${s.stdDev.getOrElse(0.0)}%.2f").getOrElse("")
            println(f"${s.name}%-18s [${s.colType.toString.stripSuffix("Type")}%-7s] unique=${s.uniqueCount}%-5d nulls=${s.nullCount}%-4d min=${s.min.getOrElse("-")}%-10s max=${s.max.getOrElse("-")}%-10s$numInfo")
          }
    case List("bench") =>
      runBenchmark()
    case _ =>
      println(
        """CsvLab v0.1.0 — Fast RFC-4180 CSV Workbench & Query Engine (Scala 3)
          |
          |Usage:
          |  csvlab serve [--port 8765]        Start interactive web studio with demo datasets
          |  csvlab query <file.csv> "<sql>"   Run a SQL-like query and print Markdown table
          |  csvlab stats <file.csv>           Print column schema & statistical profile
          |  csvlab bench                      Run reproducible throughput benchmark
          |""".stripMargin
      )

private def runBenchmark(): Unit =
  val rowCount = 50000
  val sb = new java.lang.StringBuilder("id,name,region,amount,ratio,active\n")
  var i = 0
  while i < rowCount do
    sb.append(i).append(",\"Item, #").append(i).append("\",North,").append(i * 1.25).append(',').append((i % 100) / 100.0).append(",true\n")
    i += 1
  val csv = sb.toString
  val mb = csv.getBytes(StandardCharsets.UTF_8).length / (1024.0 * 1024.0)

  // Warmup
  var w = 0
  while w < 3 do
    CsvParser.parse(csv)
    w += 1

  val iters = 10
  val t0 = System.nanoTime()
  var parsedRows = 0
  var k = 0
  while k < iters do
    parsedRows = CsvParser.parse(csv).toOption.get.rows.size
    k += 1
  val elapsedSec = (System.nanoTime() - t0) / 1e9
  val avgMs = (elapsedSec / iters) * 1000.0
  val rowsPerSec = (rowCount * iters) / elapsedSec
  val mbPerSec = (mb * iters) / elapsedSec

  val runtime = Runtime.getRuntime
  val usedMb = (runtime.totalMemory() - runtime.freeMemory()) / (1024.0 * 1024.0)

  println(s"CsvLab Benchmark ($rowCount rows, ${f"$mb%.2f"} MB payload, $iters iterations)")
  println(s"------------------------------------------------------------")
  println(f"Avg parse time : $avgMs%.2f ms")
  println(f"Throughput     : $rowsPerSec%,.0f rows/sec ($mbPerSec%.1f MB/sec)")
  println(f"Heap used      : $usedMb%.1f MB")
  println(f"Verified rows  : $parsedRows")
