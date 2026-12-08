package dev.relay.workspace;

import android.app.*;
import android.content.*;
import android.os.IBinder;
import com.jcraft.jsch.Session;
import org.json.*;
import java.util.List;

/** A single user-started run. The service owns its SSH connection if the UI goes away. */
public final class ChatService extends Service {
    private static final String WORK = "project_run", ATTENTION = "project_input";
    private static final int RUN_ID = 24, INPUT_ID = 25;
    private static Run active;
    private Run dispatched;

    static final class Run {
        final String key, mode;
        final Session session;
        final JSONArray members;
        final List<String> commands;
        final JSONObject log;
        final TeamTurn call = new TeamTurn();
        final int limit;
        final JSONArray activity;
        String speaker="";
        long turnStart;
        synchronized void beginTurn(String name) {
            speaker=name;
            turnStart=System.currentTimeMillis();
            record("Starting CLI");
        }
        synchronized void record(String detail) {
            try {
                activity.put(new JSONObject().put("at",System.currentTimeMillis()).put("agent",speaker).put("detail",detail));
                while (activity.length()>80) activity.remove(0);
            } catch(JSONException ex) { throw new IllegalStateException(ex); }
        }
        synchronized void snapshot(JSONObject into) throws JSONException {
            into.put("activity",new JSONArray(activity.toString())).put("turnStart",turnStart);
        }
        volatile boolean pause, detached;
        Run(String k, String m, Session s, JSONArray people, List<String> cmds, JSONObject state, int max) {
            key=k; mode=m; session=s; members=people; commands=cmds; log=state; limit=max;
            activity=state.optJSONArray("activity")==null?new JSONArray():state.optJSONArray("activity");
        }
    }
    static SharedPreferences store(Context c) { return c.getSharedPreferences("projectChats", MODE_PRIVATE); }
    static synchronized boolean busy() { return active != null; }
    static synchronized void pause() {
        if (active != null) { active.pause = true; active.call.cancel(); }
    }
    static synchronized boolean detach(Session s, boolean stop) {
        if (active == null || active.session != s) return false;
        active.detached = true;
        if (stop) pause();
        return true;
    }
    static synchronized JSONObject read(Context c,String key) throws JSONException {
        JSONObject log = new JSONObject(store(c).getString(key,"{}"));
        if (active!=null && active.key.equals(key)) active.snapshot(log);
        if (log.optString("phase").equals("running") && (active == null || !active.key.equals(key))) {
            log.put("phase","paused").put("status","Android interrupted the run. Review the files and resume when ready.");
        }
        return log;
    }
    static synchronized void start(Context c, Run run) throws Exception {
        if (active != null) throw new IllegalStateException("A chat run is already active.");
        active = run;
        try {
            save(c,run,"running","Starting…");
            c.startForegroundService(new Intent(c,ChatService.class));
        } catch (Exception ex) {
            active = null;
            save(c,run,"paused","Could not start background work.");
            throw ex;
        }
    }
    static void save(Context c,Run r,String phase,String status) throws JSONException {
        r.snapshot(r.log);
        r.log.put("phase",phase).put("status",status).put("mode",r.mode);
        if (!store(c).edit().putString(r.key,r.log.toString()).commit())
            throw new IllegalStateException("Could not save chat history.");
    }
    @Override public IBinder onBind(Intent intent) { return null; }
    @Override public void onCreate() {
        super.onCreate();
        NotificationManager nm=getSystemService(NotificationManager.class);
        NotificationChannel progress=new NotificationChannel(WORK,"Background project work",NotificationManager.IMPORTANCE_LOW);
        progress.setSound(null,null);
        nm.createNotificationChannel(progress);
        nm.createNotificationChannel(new NotificationChannel(ATTENTION,"Project needs your input",NotificationManager.IMPORTANCE_HIGH));
    }
    private Notification notice(String channel,String title,String body) {
        Intent open=new Intent(this,MainActivity.class).setAction("dev.relay.OPEN_CHAT")
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP|Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent tap=PendingIntent.getActivity(this,0,open,PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
        Notification.Builder n=new Notification.Builder(this,channel).setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title).setContentText(body).setContentIntent(tap)
            .setVisibility(Notification.VISIBILITY_PRIVATE);
        if (WORK.equals(channel)) n.setOnlyAlertOnce(true).setOngoing(true);
        else n.setAutoCancel(true);
        return n.build();
    }
    @Override public int onStartCommand(Intent intent,int flags,int startId) {
        final Run r;
        synchronized(ChatService.class) { r=active; }
        startForeground(RUN_ID,notice(WORK,"Relay is working","Tap to view the project chat."));
        if (r==null) { stopSelf(startId); return START_NOT_STICKY; }
        if (dispatched!=r) {
            dispatched=r;
            getSystemService(NotificationManager.class).cancel(INPUT_ID);
            Thread worker=new Thread(() -> runTurns(r,startId),"relay-project-chat");
            worker.start();
        }
        return START_NOT_STICKY;
    }
    private void runTurns(Run r,int startId) {
        boolean needsInput=false;
        try {
            ChatLoop.run(r.log,r.members,r.mode,r.limit,new ChatLoop.Driver() {
                public boolean paused() { return r.pause; }
                public String call(int index,String prompt) throws Exception {
                    JSONObject member=r.members.getJSONObject(index);
                    r.beginTurn(member.getString("name"));
                    AgentStream stream=new AgentStream(member.getInt("provider"),r::record);
                    String result=r.call.runCommand(r.session,r.commands.get(index),prompt,30,stream);
                    r.record("Turn finished");
                    return result;
                }
                public void state(String phase,String detail) throws Exception { save(ChatService.this,r,phase,detail); }
            });
            needsInput=r.log.optString("phase").equals("input");
        } catch(Exception ex) {
            try {
                save(this,r,r.pause?"paused":"input",r.pause?"Paused.":"Run interrupted: "+ex.getMessage());
                needsInput=!r.pause;
            } catch(Exception ignored) {}
        } finally {
            if (needsInput && getSystemService(NotificationManager.class).areNotificationsEnabled()) getSystemService(NotificationManager.class).notify(INPUT_ID,
                notice(ATTENTION,"Relay needs your input","Open the project chat to review and continue."));
            synchronized(ChatService.class) {
                if (r.detached) r.session.disconnect();
                stopForeground(STOP_FOREGROUND_REMOVE);
                stopSelf(startId);
                if (active==r) active=null;
            }
        }
    }
    @Override public void onTimeout(int startId,int type) { pause(); stopSelf(startId); }
}
