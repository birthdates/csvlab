# CsvLab

[![CI](https://github.com/birthdates/csvlab/actions/workflows/ci.yml/badge.svg)](https://github.com/birthdates/csvlab/actions/workflows/ci.yml)
![Scala 3](https://img.shields.io/badge/Scala-3.3.4-dc322f?logo=scala&logoColor=white)
![License](https://img.shields.io/badge/license-GPL--3.0%20%7C%20MIT-blue)

**CsvLab** is a heavily improved Scala 3 fork of [`zamblauskas/scala-csv-parser`](https://github.com/zamblauskas/scala-csv-parser) that replaces the legacy `opencsv:2.3` wrapper with a zero-dependency, RFC-4180-compliant CSV engine, a SQL-like query engine, automatic column profiling, multi-format exporting, and an interactive web studio that launches preloaded with demo datasets.

## Why I Built This

The upstream `scala-csv-parser` library had several real-world limitations when working with messy, large CSV files:
- **$O(n^2)$ row accumulation** (`acc :+ value` on `List`) in `Parser.scala`.
- **Hardcoded comma separator** in error diagnostics (`line.mkString(",")`) even for TSV/semicolon files.
- **0-based line numbers** reported on parse failures.
- **No UTF-8 BOM stripping** for Excel-exported CSVs.
- **Silent truncation** via `header.zip(line)` on malformed rows.
- **No interactive UI, query engine, profiler, or exporter** out of the box.

CsvLab fixes every one of those bugs in a clean Scala 3 engine with zero runtime dependencies and adds a full interactive workbench on top.

## Features

| Feature | Description |
| :--- | :--- |
| **RFC-4180 Scala 3 Engine** | Zero-dependency parser handling quoted fields, escaped quotes (`""`), embedded CR/LF newlines, custom delimiters (`,`, `;`, `\t`, `\|`), UTF-8 BOM stripping, duplicate header deduplication, and strict/lenient column-count checks. |
| **SQL-like Query Engine** | Execute `SELECT`, `WHERE` (`=`, `!=`, `>`, `>=`, `<`, `<=`, `LIKE`, `AND`), `GROUP BY`, `ORDER BY`, `LIMIT`, and aggregates (`COUNT`, `SUM`, `AVG`, `MIN`, `MAX`) with human-readable error messages. |
| **Automatic Column Profiler** | Type inference (`Int`, `Double`, `Boolean`, `String`), unique/null counts, min/max/mean/stddev, and distribution histograms rendered visually in the UI. |
| **Interactive Web Studio** | Launches alive on first run with 3 preloaded demo datasets (Global Cities, E-Commerce Orders, Service Telemetry), sortable/filterable grid, dark/light theme toggle, persisted query history (`~/.csvlab/history.json`), and keyboard shortcuts (`?` help, `⌘K` query, `⌘↵` run, `1/2/3` tabs). |
| **Multi-Format Export** | Export any table or query result to **CSV**, **TSV**, **JSON**, **Markdown**, or **SQL `INSERT`** statements. |
| **CLI Mode** | Run `query`, `stats`, and `bench` directly from the terminal. |

## Quick Start

Requires [scala-cli](https://scala-cli.virtuslab.org/).

```bash
# Start the interactive web studio on http://127.0.0.1:8765
make run

# Run the full munit test suite
make test

# Run the reproducible throughput benchmark
make bench

# Run a CLI query or profile a CSV file
scala-cli run . -- query path/to/file.csv "SELECT * WHERE age > 25 ORDER BY age DESC LIMIT 10"
scala-cli run . -- stats path/to/file.csv
```

## Benchmark

Reproducible with `make bench` (50,000 quoted CSV rows, **2.14 MB** payload, 3 warmup passes, 10 timed iterations on JVM Temurin 21):

| Metric | Result |
| :--- | :--- |
| Average parse time | **96.98 ms** |
| Throughput | **515,563 rows/sec** (**22.0 MB/sec**) |
| Heap used | **88.3 MB** |
| Verified rows | 50,000 / 50,000 |

## License

Upstream `zamblauskas/scala-csv-parser` files remain under the original MIT License ([`LICENSE.txt`](LICENSE.txt)). New CsvLab fork code and additions are licensed under the GNU General Public License v3.0 ([`LICENSE`](LICENSE)).
