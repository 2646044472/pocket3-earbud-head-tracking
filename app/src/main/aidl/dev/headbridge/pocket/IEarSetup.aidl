package dev.headbridge.pocket;
import dev.headbridge.pocket.IEarProgress;
interface IEarSetup {
    void destroy() = 16777114;
    String prepare(int minutes, IEarProgress progress) = 1;
    String report() = 2;
}
