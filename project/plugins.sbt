// sbt plugins (owner: build-engineer).
// Plugin versions are read from project/dependency-ledger.properties (owner: dependency-updater).
// No version literal lives in this file.

libraryDependencies ++= {
  val ledgerFile = baseDirectory.value / "dependency-ledger.properties"
  if (!ledgerFile.isFile) sys.error(s"Dependency ledger not found: $ledgerFile")
  val props = new java.util.Properties
  val in = new java.io.FileInputStream(ledgerFile)
  try props.load(in)
  finally in.close()
  def version(key: String): String =
    Option(props.getProperty(key))
      .map(_.trim)
      .filter(_.nonEmpty)
      .getOrElse(sys.error(s"Key '$key' is missing from $ledgerFile"))
  val sbtBin = (pluginCrossBuild / sbtBinaryVersion).value
  val scalaBin = (update / scalaBinaryVersion).value
  Seq(
    Defaults.sbtPluginExtra(
      "org.scalameta" % "sbt-scalafmt" % version("plugin.sbt-scalafmt.version"),
      sbtBin,
      scalaBin
    ),
    Defaults.sbtPluginExtra(
      "com.eed3si9n" % "sbt-assembly" % version("plugin.sbt-assembly.version"),
      sbtBin,
      scalaBin
    )
  )
}
