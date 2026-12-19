package csvlab

object SampleData:

  val citiesCsv: String =
    """city,country,continent,population,area_km2,gdp_per_capita,timezone
      |Tokyo,Japan,Asia,37400068,2194,42900,UTC+9
      |Delhi,India,Asia,28514000,1484,3800,UTC+5:30
      |Shanghai,China,Asia,25582000,6340,26200,UTC+8
      |Sao Paulo,Brazil,South America,21650000,1521,15800,UTC-3
      |Mexico City,Mexico,North America,21581000,1485,17200,UTC-6
      |Cairo,Egypt,Africa,20076000,3085,4100,UTC+2
      |Mumbai,India,Asia,19980000,603,5400,UTC+5:30
      |Beijing,China,Asia,19618000,16410,28500,UTC+8
      |New York,USA,North America,18819000,783,82400,UTC-5
      |Osaka,Japan,Asia,19281000,225,38100,UTC+9
      |London,UK,Europe,9046000,1572,68900,UTC+0
      |Paris,France,Europe,10901000,105,64200,UTC+1
      |Berlin,Germany,Europe,3645000,891,51400,UTC+1
      |Toronto,Canada,North America,6197000,630,54700,UTC-5
      |Sydney,Australia,Oceania,5312000,12368,61800,UTC+10
      |Singapore,Singapore,Asia,5686000,728,72800,UTC+8
      |Seoul,South Korea,Asia,9776000,605,41200,UTC+9
      |Amsterdam,Netherlands,Europe,1149000,219,70500,UTC+1
      |Stockholm,Sweden,Europe,1633000,188,69100,UTC+1
      |Zurich,Switzerland,Europe,1395000,88,96400,UTC+1
      |Lagos,Nigeria,Africa,13463000,1171,3200,UTC+1
      |Nairobi,Kenya,Africa,4397000,696,4300,UTC+3
      |Buenos Aires,Argentina,South America,14967000,203,18900,UTC-3
      |Vancouver,Canada,North America,2581000,115,52900,UTC-8
      |""".stripMargin

  val ordersCsv: String =
    """order_id,customer,region,category,units,unit_price,total,status,date
      |ORD-1001,Acme Corp,North America,Compute,12,149.50,1794.00,Completed,2026-11-01
      |ORD-1002,Nordic Cloud,Europe,Storage,50,24.00,1200.00,Completed,2026-11-02
      |ORD-1003,Kuroda Labs,Asia,Networking,8,310.00,2480.00,Shipped,2026-11-03
      |ORD-1004,Solstice AI,North America,Compute,30,149.50,4485.00,Completed,2026-11-04
      |ORD-1005,Helios Bio,Europe,Database,6,420.00,2520.00,Pending,2026-11-05
      |ORD-1006,Meridian Tech,Asia,Storage,120,24.00,2880.00,Completed,2026-11-06
      |ORD-1007,Vanguard Data,North America,Database,4,420.00,1680.00,Completed,2026-11-07
      |ORD-1008,Fjord Systems,Europe,Compute,18,149.50,2691.00,Shipped,2026-11-08
      |ORD-1009,Pampas Dev,South America,Networking,10,310.00,3100.00,Completed,2026-11-09
      |ORD-1010,Orion Robotics,North America,Compute,25,149.50,3737.50,Cancelled,2026-11-10
      |ORD-1011,Sakura Cloud,Asia,Database,9,420.00,3780.00,Completed,2026-11-11
      |ORD-1012,Alps Analytics,Europe,Storage,80,24.00,1920.00,Completed,2026-11-12
      |ORD-1013,Redwood IO,North America,Networking,15,310.00,4650.00,Completed,2026-11-13
      |ORD-1014,Atlas Freight,Africa,Storage,40,24.00,960.00,Pending,2026-11-14
      |ORD-1015,Harbor AI,Oceania,Compute,22,149.50,3289.00,Completed,2026-11-15
      |ORD-1016,Boreal Labs,North America,Database,7,420.00,2940.00,Shipped,2026-11-16
      |""".stripMargin

  val telemetryCsv: String =
    """service,region,endpoint,requests_per_sec,p50_ms,p99_ms,error_rate_pct,cpu_pct,mem_mb
      |api-gateway,us-east,POST /v1/query,4820,12.4,48.2,0.12,64.5,1420
      |api-gateway,eu-west,POST /v1/query,3190,14.1,52.8,0.08,51.2,1280
      |parser-worker,us-east,INTERNAL parse,9400,3.2,11.6,0.01,78.9,2048
      |parser-worker,ap-south,INTERNAL parse,6120,4.5,18.4,0.05,59.4,1890
      |export-svc,us-east,GET /v1/export,780,42.0,165.3,0.34,44.1,3072
      |export-svc,eu-west,GET /v1/export,540,39.5,148.0,0.22,36.8,2640
      |auth-service,us-east,POST /v1/token,2210,8.7,29.4,0.03,28.5,640
      |auth-service,eu-west,POST /v1/token,1680,9.1,31.0,0.02,24.1,590
      |query-planner,us-east,INTERNAL plan,4100,6.8,24.7,0.06,61.0,1536
      |query-planner,ap-south,INTERNAL plan,2850,7.9,33.2,0.11,48.7,1408
      |profiler-svc,eu-west,GET /v1/profile,620,55.2,210.5,0.45,71.3,3584
      |profiler-svc,us-east,GET /v1/profile,890,51.8,195.2,0.31,74.6,3840
      |""".stripMargin

  def loadAll(): Vector[CsvDataset] =
    val defs = Vector(
      ("cities", "Global Cities", citiesCsv),
      ("orders", "E-Commerce Orders", ordersCsv),
      ("telemetry", "Service Telemetry", telemetryCsv)
    )
    defs.flatMap { case (id, name, csv) =>
      CsvParser.parse(csv).toOption.map(raw =>
        CsvDataset(id, name, raw.headers, raw.rows, ',', raw.warnings)
      )
    }
