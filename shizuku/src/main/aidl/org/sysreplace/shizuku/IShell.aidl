package org.sysreplace.shizuku;

interface IShell {
    String run(String command) = 1;
    /** Uninstalls through the package installer (as Canta does). Answer: "status\nmessage", status 0 = success. */
    String uninstall(String pkg, int userId, int flags) = 2;
    void destroy() = 16777114;
}
