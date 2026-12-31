package org.sysreplace.shizuku;

interface IShell {
    String run(String command) = 1;
    void destroy() = 16777114;
}
