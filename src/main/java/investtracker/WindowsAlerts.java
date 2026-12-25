package investtracker;

import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.Structure;
import com.sun.jna.platform.win32.User32;
import com.sun.jna.platform.win32.WinDef.HWND;
import com.sun.jna.win32.StdCallLibrary;
import java.util.Arrays;

/** Optional Windows notification area. Call show and close on the Minecraft client thread.
 * No AWT SystemTray (Minecraft can be headless), shell commands or external programs. */
final class WindowsAlerts implements AutoCloseable {
    private Tray tray;
    private boolean disabled=!System.getProperty("os.name","").startsWith("Windows");

    void show(String title,String text){
        if(disabled||text==null||text.isBlank())return;
        try{
            if(tray==null)tray=new Tray();
            tray.show(title,text);
        }catch(RuntimeException | LinkageError unavailable){close();}
    }
    @Override public void close(){
        disabled=true;
        try{if(tray!=null)tray.close();}
        catch(RuntimeException | LinkageError ignored){}
        finally{tray=null;}
    }

    static void copy(String value,char[] buffer){
        Arrays.fill(buffer,'\0');
        if(value==null)return;
        int n=Math.min(value.length(),buffer.length-1);
        if(n>0 && Character.isHighSurrogate(value.charAt(n-1)))n--;
        value.getChars(0,n,buffer,0);
    }
    private interface Shell extends StdCallLibrary {
        boolean Shell_NotifyIconW(int operation,NotifyIcon info);
    }
    private interface Icons extends StdCallLibrary {
        Pointer LoadIconW(Pointer instance,Pointer resource);
    }
    // Native NOTIFYICONDATAW layout on Windows. uVersion shares its slot with uTimeout.
    @Structure.FieldOrder({"cbSize","hWnd","uID","uFlags","uCallbackMessage","hIcon","szTip",
            "dwState","dwStateMask","szInfo","uVersion","szInfoTitle","dwInfoFlags","guidItem","hBalloonIcon"})
    public static final class NotifyIcon extends Structure {
        public int cbSize;
        public HWND hWnd;
        public int uID=1,uFlags,uCallbackMessage;
        public Pointer hIcon;
        public char[] szTip=new char[128];
        public int dwState,dwStateMask;
        public char[] szInfo=new char[256];
        public int uVersion=4;
        public char[] szInfoTitle=new char[64];
        public int dwInfoFlags;
        public byte[] guidItem=new byte[16];
        public Pointer hBalloonIcon;
    }
    static final class Tray implements AutoCloseable {
        private static final int ADD=0,MODIFY=1,DELETE=2,SET_VERSION=4;
        private static final int ICON=2,TIP=4,INFO=16,SHOW_TIP=128;
        private final Shell shell=Native.load("shell32",Shell.class);
        private final NotifyIcon data=new NotifyIcon();
        private boolean registered;

        Tray(){
            data.cbSize=data.size();
            data.dwInfoFlags=1|16|128; // NIIF_INFO, NIIF_NOSOUND, NIIF_RESPECT_QUIET_TIME
            copy("InvestTracker",data.szTip);
            data.hIcon=Native.load("user32",Icons.class).LoadIconW(null,Pointer.createConstant(32516)); // shared IDI_INFORMATION
            if(data.hIcon==null)throw new IllegalStateException("No system icon");
            // HWND_MESSAGE is a signed pointer-sized -3. JNA 5.17's int constant
            // zero-extends to 0x00000000FFFFFFFD on Win64 (ERROR_INVALID_WINDOW_HANDLE).
            HWND messageOnly=new HWND(Pointer.createConstant(-3L));
            data.hWnd=User32.INSTANCE.CreateWindowEx(0,"STATIC","InvestTracker",0,0,0,0,0,
                    messageOnly,null,null,null);
            if(data.hWnd==null)throw new IllegalStateException("No message window: "+Native.getLastError());
        }
        void show(String title,String text){
            copy(title,data.szInfoTitle);
            copy(text,data.szInfo);
            data.uFlags=INFO;
            if(registered && shell.Shell_NotifyIconW(MODIFY,data))return;
            // Explorer can restart during the game and forget registered icons.
            data.uFlags=TIP|SHOW_TIP|ICON;
            registered=shell.Shell_NotifyIconW(ADD,data);
            if(registered){
                shell.Shell_NotifyIconW(SET_VERSION,data);
                data.uFlags=INFO;
                shell.Shell_NotifyIconW(MODIFY,data);
            }
        }
        @Override public void close(){
            try{if(registered)shell.Shell_NotifyIconW(DELETE,data);}
            finally{User32.INSTANCE.DestroyWindow(data.hWnd);}
        }
    }
}
