package si.srtprevajalnik.gpt;

import android.app.*;
import android.content.*;
import android.os.*;
import java.io.*;
import org.json.*;

/** One durable queue. Stopping a native encoder discards only its temporary output. */
public final class SyncService extends Service {
    static final String CHANNEL="subtitle-sync";
    static volatile boolean busy;
    static volatile String status="";
    static volatile int total,percent;
    private volatile SyncWork work;
    private volatile Thread thread;
    private volatile boolean stopping,discard;
    static File plan(Context c){return new File(c.getFilesDir(),"sync-plan.json");}
    static void start(Context c,JSONObject task)throws Exception{
        if(busy)return;
        if(task!=null)JobStore.write(plan(c),task.toString());
        busy=true;total=percent=0;status=Ui.t("Pripravljam film …");
        try{c.startForegroundService(new Intent(c,SyncService.class));}
        catch(Exception e){busy=false;throw e;}
    }
    static void stop(Context c,boolean cancel){
        if(busy)c.startService(new Intent(c,SyncService.class).setAction(cancel?"cancel":"pause"));
        else if(cancel){plan(c).delete();status=Ui.t("Preklicano");}
    }
    private void halt(){
        stopping=true;
        var worker=thread;if(worker!=null)worker.interrupt();
        var w=work;if(w!=null)w.abort();
    }
    @Override public IBinder onBind(Intent intent){return null;}
    @Override public void onTimeout(int id,int type){halt();stopSelf();}
    @Override public void onDestroy(){halt();super.onDestroy();}
    private Notification note(){
        var open=PendingIntent.getActivity(this,71,new Intent(this,SyncActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this,CHANNEL).setSmallIcon(R.drawable.ic_sync).setContentTitle(Ui.t(HomeActivity.SYNC))
            .setContentText(status).setContentIntent(open).setProgress(100,total,false).setOngoing(true).build();
    }
    @Override public int onStartCommand(Intent intent,int flags,int id){
        if(intent==null||intent.getAction()!=null){
            discard=intent!=null&&"cancel".equals(intent.getAction());halt();if(thread==null)stopSelf();return START_NOT_STICKY;
        }
        if(thread!=null)return START_NOT_STICKY;
        var manager=getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel(CHANNEL,Ui.t(HomeActivity.SYNC),NotificationManager.IMPORTANCE_LOW));
        startForeground(71,note());
        thread=new Thread(()->{
            try{
                work=new SyncWork(this,()->{if(stopping||Thread.currentThread().isInterrupted())throw new InterruptedException();});
                work.run(SyncStore.read(plan(this)),(msg,pct,overall)->{
                    boolean changed=total!=overall;
                    status=msg;percent=pct;total=overall;
                    if(changed)manager.notify(71,note());
                });
                plan(this).delete();status=Ui.t("Dokončano");percent=total=100;
            }catch(Exception e){
                if(discard)plan(this).delete();
                status=stopping?Ui.t(discard?"Preklicano":"Začasno ustavljeno"):status+"\n"+Ui.t("Napaka")+" · "+Ui.message(e.getMessage()==null?e.getClass().getSimpleName():e.getMessage());
            }finally{
                new Handler(Looper.getMainLooper()).post(()->{stopForeground(STOP_FOREGROUND_REMOVE);stopSelf();busy=false;});
            }
        },"subtitle-sync");
        thread.start();return START_NOT_STICKY;
    }
}
