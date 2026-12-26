name := "TEMMitoMacro"
organization := "temmitomacro"
version := "0.1.0"

// Compile with 3.3.6. Scala 3.3.0 cannot read the JDK 21 and JDK 25 class
// files ("bad constant pool index"). 3.3.6 is the Scala 3 on PATH and the
// first 3.3 patch whose JDK 25 notes list this JDK. The plugin JAR does not
// bundle Scala or ij.jar. Fiji 2.18 runs it on scala3-library 3.3.0, the
// same 3.3 LTS line. sbt-imagej keeps ij.jar out of the sandbox plugins
// directory; Fiji already provides ImageJ and Scala.
scalaVersion := "3.3.6"

libraryDependencies += "net.imagej" % "ij" % "1.54p"
libraryDependencies += "org.scalameta" %% "munit" % "1.3.7" % Test

testFrameworks += new TestFramework("munit.Framework")

scalacOptions ++= Seq(
  "-unchecked",
  "-deprecation",
  "-feature"
)

fork := true

// https://github.com/jpsacha/sbt-imagej
ijRuntimeSubDir := "sandbox"
ijPluginsSubDir := "TEMMitoMacro"
ijCleanBeforePrepareRun := true
cleanFiles += ijPluginsDir.value
