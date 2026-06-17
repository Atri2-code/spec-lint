ThisBuild / version      := "0.1.0"
ThisBuild / scalaVersion := "2.13.14"
ThisBuild / organization := "io.speclint"

lazy val root = (project in file("."))
  .settings(
    name := "spec-lint",
    libraryDependencies ++= Seq(
      "io.circe"        %% "circe-core"      % "0.14.7",
      "io.circe"        %% "circe-generic"   % "0.14.7",
      "io.circe"        %% "circe-parser"    % "0.14.7",
      "io.circe"        %% "circe-yaml"      % "0.15.1",
      "com.github.scopt" %% "scopt"          % "4.1.0",
      "org.postgresql"  %  "postgresql"      % "42.7.3",
      "com.typesafe"    %  "config"          % "1.4.3",
      "org.scalatest"   %% "scalatest"       % "3.2.18" % Test
    ),
    Compile / mainClass := Some("speclint.Main"),
    assembly / mainClass := Some("speclint.Main"),
    assembly / assemblyJarName := "spec-lint.jar"
  )
