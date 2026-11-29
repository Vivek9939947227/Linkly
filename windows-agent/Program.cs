using System;
using System.Threading;
using System.Windows.Forms;
using LinklyAgent.UI;

namespace LinklyAgent;

internal static class Program
{
    public const string SingleInstanceMutexName = "Global\\LinklyWindowsAgentMutex";
    public const string ShowDashboardEventName = "Global\\LinklyWindowsAgentShowEvent";

    [STAThread]
    private static void Main()
    {
        using var singleInstance = new Mutex(true, SingleInstanceMutexName, out bool createdNew);
        using var showEvent = new EventWaitHandle(false, EventResetMode.AutoReset, ShowDashboardEventName);

        if (!createdNew)
        {
            showEvent.Set();
            return;
        }

        ApplicationConfiguration.Initialize();
        Application.Run(new TrayApplicationContext(showEvent));
    }
}
