package csvlab

import munit.FunSuite

class CsvLabSpec extends FunSuite:

  test("parses basic CSV with header") {
    val csv = "name,age,city\nAlice,30,Toronto\nBob,25,Vancouver\n"
    val res = CsvParser.parse(csv)
    assert(res.isRight)
    val raw = res.toOption.get
    assertEquals(raw.headers, Vector("name", "age", "city"))
    assertEquals(raw.rows.size, 2)
    assertEquals(raw.rows(0), Vector("Alice", "30", "Toronto"))
    assertEquals(raw.warnings, Vector.empty)
  }

  test("strips UTF-8 BOM from Excel-exported CSV") {
    val csv = "\uFEFFid,label\n1,ok\n"
    val raw = CsvParser.parse(csv).toOption.get
    assertEquals(raw.headers, Vector("id", "label"))
    assertEquals(raw.rows, Vector(Vector("1", "ok")))
  }

  test("handles quoted fields, escaped quotes, and embedded newlines") {
    val q = "\""
    val csv = s"id,note\n1,${q}hello, world${q}\n2,${q}line1\nline2${q}\n3,${q}she said ${q}${q}hi${q}${q}${q}\n"
    val raw = CsvParser.parse(csv).toOption.get
    assertEquals(raw.rows.size, 3)
    assertEquals(raw.rows(0)(1), "hello, world")
    assertEquals(raw.rows(1)(1), "line1\nline2")
    assertEquals(raw.rows(2)(1), "she said \"hi\"")
  }

  test("reports accurate 1-based line number on strict column mismatch") {
    val csv = "a,b,c\n1,2,3\n4,5\n"
    val err = CsvParser.parse(csv, ParseOptions(strictColumnCount = true)).left.toOption.get
    assertEquals(err.lineNumber, 3)
    assert(err.message.contains("Expected 3 columns"))
  }

  test("supports semicolon and tab separators") {
    val semi = "a;b\n1;2\n"
    assertEquals(CsvParser.parse(semi, ParseOptions(separator = ';')).toOption.get.rows, Vector(Vector("1", "2")))
    val tsv = "a\tb\n3\t4\n"
    assertEquals(CsvParser.parse(tsv, ParseOptions(separator = '\t')).toOption.get.rows, Vector(Vector("3", "4")))
  }

  test("deduplicates duplicate header names") {
    val csv = "id,val,val\n1,a,b\n"
    val raw = CsvParser.parse(csv).toOption.get
    assertEquals(raw.headers, Vector("id", "val", "val_2"))
  }

  test("rejects unterminated quoted field cleanly") {
    val csv = "a,b\n1,\"oops\n"
    val err = CsvParser.parse(csv).left.toOption.get
    assert(err.message.contains("Unterminated"))
  }

  test("infers column types and computes numeric profile stats") {
    val csv = "name,score,active\nA,10,true\nB,20,false\nC,30,true\n"
    val raw = CsvParser.parse(csv).toOption.get
    val ds = CsvDataset("t", "test", raw.headers, raw.rows)
    assertEquals(ds.columnTypes, Vector(ColumnType.StringType, ColumnType.IntType, ColumnType.BooleanType))
    val scoreStats = ds.profileColumn(1)
    assertEquals(scoreStats.min, Some("10"))
    assertEquals(scoreStats.max, Some("30"))
    assertEquals(scoreStats.mean, Some(20.0))
  }

  test("executes SQL SELECT, WHERE, GROUP BY, ORDER BY, and LIMIT") {
    val ds = SampleData.loadAll().find(_.id == "cities").get
    val q1 = QueryEngine.execute(ds, "SELECT city, population WHERE continent = 'Europe' ORDER BY population DESC LIMIT 3").toOption.get
    assertEquals(q1.rows.size, 3)
    assertEquals(q1.rows.head(0), "Paris")

    val q2 = QueryEngine.execute(ds, "SELECT continent, COUNT(*) AS cnt GROUP BY continent ORDER BY cnt DESC").toOption.get
    assertEquals(q2.rows.head(0), "Asia")
    assertEquals(q2.rows.head(1), "8")
  }

  test("returns clean error message for invalid SQL query") {
    val ds = SampleData.loadAll().head
    assert(QueryEngine.execute(ds, "DROP TABLE cities").isLeft)
    assert(QueryEngine.execute(ds, "SELECT nonexistent_col").isLeft)
    assert(QueryEngine.execute(ds, "").isLeft)
  }

  test("exports to CSV, TSV, JSON, Markdown, and SQL") {
    val h = Vector("id", "name")
    val r = Vector(Vector("1", "Alpha, Inc"), Vector("2", "Beta"))
    assert(CsvExporter.toCsv(h, r).contains("\"Alpha, Inc\""))
    assert(CsvExporter.toTsv(h, r).contains("id\tname"))
    assert(CsvExporter.toJson(h, r).contains("\"name\": \"Beta\""))
    assert(CsvExporter.toMarkdown(h, r).contains("| --- | --- |"))
    assert(CsvExporter.toSql("companies", h, r).contains("INSERT INTO companies"))
  }
