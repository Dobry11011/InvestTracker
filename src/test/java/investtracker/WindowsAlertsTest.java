package investtracker;

import com.sun.jna.Native;

public final class WindowsAlertsTest {
    public static void main(String[] args){
        System.setProperty("java.awt.headless","true");
        char[] text=new char[8];
        WindowsAlerts.copy("Заказ 1",text);
        assert new String(text).equals("Заказ 1\0");
        WindowsAlerts.copy("123456🚀",text);
        assert new String(text).equals("123456\0\0");
        WindowsAlerts.copy("Ок",text);
        assert new String(text).equals("Ок\0\0\0\0\0\0");
        try(var alerts=new WindowsAlerts()){
            alerts.show(""," ");
            alerts.close();
            alerts.show("closed","ignored");
        }
        if(System.getProperty("os.name","").startsWith("Windows")){
            assert new WindowsAlerts.NotifyIcon().size()==(Native.POINTER_SIZE==8?976:956);
            // Exercise the native message-only window. Do not send a real desktop notification.
            try(var tray=new WindowsAlerts.Tray()){}
        }
        System.out.println("WindowsAlertsTest OK (headless, UTF-16; no desktop messages sent)");
    }
}
