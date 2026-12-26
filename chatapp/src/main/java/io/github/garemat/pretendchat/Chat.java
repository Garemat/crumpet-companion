package io.github.garemat.pretendchat;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Person;
import android.app.RemoteInput;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.util.Log;

/** Posts a chat message with a reply box, the way real chat apps do, and logs what's typed into it. */
public class Chat extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent in) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        String who = in.getStringExtra("who");
        Bundle typed = RemoteInput.getResultsFromIntent(in);
        if (typed != null) {
            Log.i("PretendChat", who + "|" + typed.getCharSequence("words"));
            return;
        }
        if (!"write".equals(in.getAction())) {
            nm.cancelAll();
            return;
        }
        nm.createNotificationChannel(new NotificationChannel("chats", "Chats", NotificationManager.IMPORTANCE_DEFAULT));
        PendingIntent reply = PendingIntent.getBroadcast(c, who.hashCode(), new Intent(c, Chat.class).setAction("reply").putExtra("who", who),
                PendingIntent.FLAG_MUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        nm.notify(who.hashCode(), new Notification.Builder(c, "chats")
                .setSmallIcon(android.R.drawable.sym_action_chat)
                .setStyle(new Notification.MessagingStyle(new Person.Builder().setName("Me").build())
                        .addMessage(in.getStringExtra("text"), System.currentTimeMillis(), new Person.Builder().setName(who).build()))
                .addAction(new Notification.Action.Builder(null, "Reply", reply)
                        .addRemoteInput(new RemoteInput.Builder("words").build()).build())
                .build());
    }
}
