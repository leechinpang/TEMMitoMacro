name := "TEMMitoMacro"
organization := "temmitomacro"
version := "0.1.0"

// Compile with 2.13.18. Scala 2.13.10 cannot read the JDK 21 class files that
// current sbt uses for the compiler bridge. The plugin JAR does not bundle
// Scala or ij.jar. Fiji 2.18 runs it on scala-library 2.13.10, which is binary
// compatible for this code. sbt-imagej keeps ij.jar out of the sandbox plugins
// directory; Fiji already provides ImageJ and Scala.
scalaVersion := "2.13.18"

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
