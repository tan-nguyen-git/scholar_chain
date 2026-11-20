package scholarchain.spark

import java.util.concurrent.ConcurrentHashMap

import scala.jdk.CollectionConverters.*

import org.apache.spark.scheduler.{SparkListener, SparkListenerEvent}
import org.apache.spark.sql.execution.ui.{
  SparkListenerSQLAdaptiveExecutionUpdate,
  SparkListenerSQLExecutionStart
}
import org.scalatest.funsuite.AnyFunSuite
import org.scalatest.matchers.should.Matchers

import scholarchain.core.model.*

/**
 * The plan size of the record builds of jobs 4 to 8 (components, k-core, communities, bridges,
 * paths). A persisted frame nests the plan of everything it was built from, and the explain string
 * of an adaptive plan prints the current and the initial plan at each nesting level, so a
 * `RecordRows.build` over frames that were not cut had explain strings of up to 84 MB on the 10k
 * cohort (EMR run of 2026-11-19: driver heap exhaustion). The depth of the lineage does not depend
 * on the data size, so a small fixture shows it. This test records the explain string
 * (physicalPlanDescription, the string the event log and the UI store) of every SQL execution of a
 * whole [[AnalyticsRun]]. `AnalyticsRun` cuts the node and edge tables of jobs 4 to 8 once.
 */
class RecordBuildPlanSpec extends AnyFunSuite with Matchers {
  private val spark = TestSpark.session
  private val w = TimeWindow.yearly(2020)

  private def team(key: String, names: String*): FixtureWork =
    FixtureWork(s"conf/t/$key", Some(2020), names.toVector.map(n => Slot(n)))

  // Two 4-cliques joined by one edge, a pair, an isolated researcher and a chain.
  private val corpus: Vector[FixtureWork] = Vector(
    team("K1", "A1", "A2", "A3", "A4"),
    team("K2", "B1", "B2", "B3", "B4"),
    team("BR", "A4", "B1"),
    team("CC", "C1", "C2"),
    team("DD", "D1"),
    team("L1", "P1", "P2"),
    team("L2", "P2", "P3"),
    team("L3", "P3", "P4"),
    team("L4", "P4", "P5")
  )

  /** The largest explain string per SQL execution, keyed by the call site of the execution. */
  private final class PlanRecorder extends SparkListener {
    private val descriptionOf = new ConcurrentHashMap[Long, String]()
    private val maxOf = new ConcurrentHashMap[Long, Int]()
    @volatile var events = 0
    private def see(id: Long, text: String): Unit = {
      val _ = maxOf.merge(id, text.length, (a, b) => math.max(a, b))
      events += 1
    }
    override def onOtherEvent(event: SparkListenerEvent): Unit = event match {
      case e: SparkListenerSQLExecutionStart =>
        descriptionOf.put(e.executionId, e.description)
        see(e.executionId, e.physicalPlanDescription)
      case e: SparkListenerSQLAdaptiveExecutionUpdate =>
        see(e.executionId, e.physicalPlanDescription)
      case _ => ()
    }

    /** The listener bus is asynchronous: wait until no event arrived for a while. */
    def settle(): Unit = {
      var last = -1
      var stable = 0
      var waited = 0
      while (stable < 6 && waited < 800) {
        Thread.sleep(250)
        waited += 1
        if (events == last) stable += 1
        else { stable = 0; last = events }
      }
    }

    /** (execution id, call site, largest explain string) of every execution seen. */
    def executions: Vector[(Long, String, Int)] =
      maxOf.asScala.toVector
        .map((id, len) => (id, descriptionOf.getOrDefault(id, "?"), len))
        .sortBy(-_._3)
  }

  test("no SQL execution of a whole run has an explain string above the bound") {
    val bound = 3000000 // with the cuts the largest is about 1 MB; without them 171 MB
    val recorder = new PlanRecorder
    spark.sparkContext.addSparkListener(recorder)
    try {
      val dir = Fixture.tempDir("rbp")
      val in = Fixture.write(dir, corpus)
      val base = Fixture.config(in, dir.resolve("out"), Vector(w), runId = Fixture.SparkRun)
      val cfg = base.copy(pathMaxHops = 3, pathPairsFile = None, shufflePartitions = Some(4))
      val r = AnalyticsRun.run(spark, cfg)
      r.manifest.status shouldBe SparkRunStatus.Completed
      recorder.settle()
    } finally spark.sparkContext.removeSparkListener(recorder)
    val top = recorder.executions.take(8)
    info(top.map((id, d, n) => s"exec $id [$d] $n chars").mkString("; "))
    recorder.executions.size should be > 50 // the run was observed
    top.head._3 should be < bound
  }
}
