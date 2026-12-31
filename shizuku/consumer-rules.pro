# Shizuku starts the user service by class name in another process.
-keep class org.sysreplace.shizuku.ShellService { <init>(...); *; }
-keep class org.sysreplace.shizuku.IShell { *; }
-keep class org.sysreplace.shizuku.IShell$* { *; }
