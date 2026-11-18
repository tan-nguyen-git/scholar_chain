package scholarchain.storage.load

import java.io.PrintStream
import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path, Paths, StandardOpenOption}

import scala.util.control.NonFatal

/**
 * The runnable entry point of the load runner. Run it with a classpath exported by sbt, not through
 * sbt, so that the operator's shell and default AWS credential chain apply to it alone:
 *
 * {{{
 * sbt --batch "export storage/Runtime/fullClasspath"
 * java -cp "<that classpath>" scholarchain.storage.load.LoadMain --help
 * }}}
 *
 * Nothing here reads or prints a credential, a profile name or an account identifier. The process
 * environment is read only for the variable names in [[LoadEnv]] and the approved `SCHOLARCHAIN_*`
 * configuration names, and only their logical-name values are used.
 *
 * Exit codes: 0 complete, 1 complete with errors or conflicts, 2 refused (bad arguments, a safety
 * rail, a missing name), 3 a stage failed, 4 aborted at an error or throttle limit, 5 the report
 * matched a secret-like pattern and was withheld, 6 the report file could not be written.
 */
object LoadMain {

  def main(args: Array[String]): Unit =
    System.exit(run(args.toVector, sys.env, new AwsLoadClients, System.out, System.err))

  /** The whole program, with its inputs and outputs injected so a test needs no process. */
  def run(
      args: Vector[String],
      env: Map[String, String],
      clients: LoadClients,
      out: PrintStream,
      err: PrintStream,
      runner: Option[LoadRunner] = None
  ): Int =
    LoadOptions.parse(args) match {
      case Left(message) =>
        err.println(s"load runner: $message")
        2
      case Right(LoadCommand.Help) =>
        out.println(LoadOptions.help)
        0
      case Right(LoadCommand.Run(options)) =>
        val target = options.reportOut.map(Paths.get(_))
        target.flatMap(refusalOf) match {
          case Some(message) =>
            err.println(s"load runner: $message")
            2
          case None =>
            val result = runner.getOrElse(new LoadRunner(env, clients)).run(options)
            out.println(result.text)
            if (!result.clean) {
              // A report that matched a secret-like pattern is withheld: it is not written to a file.
              if (target.isDefined)
                err.println("load runner: the report was withheld, so --report-out was not written")
              result.exitCode
            } else
              target match {
                case Some(path) if writeReport(path, result.text, err) => result.exitCode
                case Some(_) => 6
                case None => result.exitCode
              }
        }
    }

  /** A report file is created, never overwritten, so an earlier report is never lost. */
  private def refusalOf(path: Path): Option[String] =
    if (Files.exists(path))
      Some("--report-out names a file that already exists; it is not overwritten")
    else if (
      path.toAbsolutePath.getParent == null || !Files.isDirectory(path.toAbsolutePath.getParent)
    )
      Some("--report-out names a file in a directory that does not exist")
    else None

  private def writeReport(path: Path, text: String, err: PrintStream): Boolean =
    try {
      Files.write(
        path,
        (text + "\n").getBytes(StandardCharsets.UTF_8),
        StandardOpenOption.CREATE_NEW,
        StandardOpenOption.WRITE
      )
      true
    } catch {
      case NonFatal(e) =>
        err.println(s"load runner: the report file was not written (${e.getClass.getSimpleName})")
        false
    }
}
