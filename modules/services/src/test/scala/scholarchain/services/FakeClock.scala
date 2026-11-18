package scholarchain.services

/** A clock that moves only when the code sleeps (or a fake call says so): no test waits. */
final class FakeClock {
  private var t = 0L
  val sleeps = scala.collection.mutable.ArrayBuffer.empty[Long]

  def now(): Long = t
  def advance(ms: Long): Unit = t += ms
  def sleep(ms: Long): Unit = { sleeps += ms; t += ms }
}
