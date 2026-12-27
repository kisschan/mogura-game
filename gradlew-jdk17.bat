@echo off
setlocal EnableExtensions DisableDelayedExpansion

rem Use the verified Microsoft JDK for this invocation only.
set "JAVA_HOME=C:\Program Files\Microsoft\jdk-17.0.21.102-hotspot"
if not exist "%JAVA_HOME%\bin\java.exe" goto missingJdk
if not exist "%JAVA_HOME%\bin\javac.exe" goto missingJdk
set "PATH=%JAVA_HOME%\bin;%PATH%"

:checkArguments
rem A standalone -- would hide the pinned options from Gradle's parser.
if "%~1"=="--" goto unsupportedArguments
if "%~1"=="" goto checkEndOfArguments
shift /1
goto checkArguments

:checkEndOfArguments
rem Distinguish the end of arguments from an explicitly empty argument.
if "%1"=="" goto runGradle
shift /1
goto checkArguments

:runGradle
rem Keep the pinned settings after user arguments so they cannot be overridden.
rem Both switches are needed to exclude cached and auto-detected older JDKs.
call "%~dp0gradlew.bat" %* --project-dir "%~dp0." --no-daemon "-Dorg.gradle.java.home=%JAVA_HOME%" "-Dorg.gradle.java.installations.auto-detect=false" "-Dorg.gradle.java.installations.auto-download=false" "-Dorg.gradle.java.installations.fromEnv=JAVA_HOME" "-Dorg.gradle.java.installations.paths=%JAVA_HOME%"
exit /b %ERRORLEVEL%

:unsupportedArguments
1>&2 echo ERROR: A standalone -- is not supported by this JDK-pinned launcher.
exit /b 2

:missingJdk
1>&2 echo ERROR: Microsoft JDK 17.0.21.1 is required at "%JAVA_HOME%".
1>&2 echo No other Java installation will be used.
exit /b 1
