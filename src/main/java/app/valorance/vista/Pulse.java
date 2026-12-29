package app.valorance.vista;
import android.app.Notification;
import android.service.notification.*;
import java.util.*;

public class Pulse extends NotificationListenerService {
    static Pulse active;
    static Runnable changed;
    void update(){if(changed!=null)changed.run();}
    public void onListenerConnected(){active=this;update();}
    public void onListenerDisconnected(){active=null;update();}
    public void onNotificationPosted(StatusBarNotification n){update();}
    public void onNotificationRemoved(StatusBarNotification n){update();}
    public void onDestroy(){if(active==this)active=null;update();super.onDestroy();}
    static Map<String,List<StatusBarNotification>> current(){
        Map<String,List<StatusBarNotification>> result=new HashMap<>();
        if(active==null)return result;
        try{
            StatusBarNotification[] items=active.getActiveNotifications();
            if(items==null)return result;
            for(StatusBarNotification s:items){
                Notification n=s.getNotification();
                if((n.flags&Notification.FLAG_GROUP_SUMMARY)!=0||n.visibility==Notification.VISIBILITY_SECRET)continue;
                result.computeIfAbsent(s.getPackageName(),k->new ArrayList<>()).add(s);
            }
        }catch(SecurityException ignored){}
        return result;
    }
}
