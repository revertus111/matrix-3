@echo off
setlocal
pushd "%~dp0"
set "JAVA_TOOL_OPTIONS=-Ddiag.frameTrace=true %JAVA_TOOL_OPTIONS%"
echo [RS830 TRACE] Capturing the existing client loop. Close the client to save the trace.
call gradlew.bat run
set "EXIT_CODE=%ERRORLEVEL%"
popd
echo [RS830 TRACE] Output: Client\.cache\profiles\rs830-frame-last.csv
pause
exit /b %EXIT_CODE%
