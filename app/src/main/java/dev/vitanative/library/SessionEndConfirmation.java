package dev.vitanative.library;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.view.KeyEvent;
import android.view.View;
import android.widget.Button;

/** One affirmative action per displayed confirmation. No persistent opt-out,
 * timer, implicit consent, or generic close-to-confirm behaviour. */
public final class SessionEndConfirmation {
    public enum Kind {
        EXIT(R.string.quick_menu_confirm_exit,R.string.quick_menu_exit_message,
                R.string.quick_menu_exit,R.string.cancel),
        RESTART(R.string.quick_menu_confirm_restart,R.string.quick_menu_restart_message,
                R.string.quick_menu_restart,R.string.cancel),
        APPLY_SETTINGS(R.string.session_confirm_settings_title,R.string.session_confirm_settings_message,
                R.string.session_confirm_now,R.string.session_confirm_later),
        APPLY_LANGUAGE(R.string.session_confirm_language_title,R.string.session_confirm_language_message,
                R.string.session_confirm_now,R.string.session_confirm_later),
        REBUILD(R.string.settings_rebuild_title,R.string.settings_rebuild_message,
                R.string.settings_rebuild_now,R.string.settings_rebuild_later);

        final int title,message,positive,negative;
        Kind(int title,int message,int positive,int negative){
            this.title=title;this.message=message;this.positive=positive;this.negative=negative;
        }
    }

    private SessionEndConfirmation(){}

    public static void show(Activity owner,Kind kind,Runnable confirmed,Runnable declined,Runnable dismissed){
        if(owner.isFinishing()||owner.isDestroyed()){
            if(dismissed!=null)dismissed.run();
            return;
        }
        boolean[] decided={false};
        var dialog=new ReviewSheet.Builder(owner)
                .setTitle(kind.title).setMessage(kind.message)
                .setCancelable(kind!=Kind.APPLY_SETTINGS&&kind!=Kind.REBUILD)
                .setNegativeButton(kind.negative,(d,which)->{
                    if(decided[0])return;
                    decided[0]=true;
                    if(declined!=null)declined.run();
                })
                .setPositiveButton(kind.positive,(d,which)->{
                    if(decided[0])return;
                    decided[0]=true;
                    if(!owner.isFinishing()&&!owner.isDestroyed())confirmed.run();
                }).create();
        dialog.setOnDismissListener(d->{if(dismissed!=null)dismissed.run();});
        // Prefer the non-destructive control for controller navigation.
        dialog.setOnShowListener(d->{
            var cancel=dialog.getButton(DialogInterface.BUTTON_NEGATIVE);
            if(cancel!=null&&!cancel.isInTouchMode())cancel.requestFocus();
        });
        int[] pressed={0,-1};
        View[] target={null};
        dialog.setOnKeyListener((d,key,event)->{
            if(key!=KeyEvent.KEYCODE_BUTTON_A&&key!=KeyEvent.KEYCODE_BUTTON_B)return false;
            if(event.getAction()==KeyEvent.ACTION_DOWN&&event.getRepeatCount()==0){
                pressed[0]=key;pressed[1]=event.getDeviceId();
                target[0]=key==KeyEvent.KEYCODE_BUTTON_B
                        ?dialog.getButton(DialogInterface.BUTTON_NEGATIVE):dialog.getCurrentFocus();
            }else if(event.getAction()==KeyEvent.ACTION_UP&&pressed[0]==key&&pressed[1]==event.getDeviceId()){
                View chosen=target[0];pressed[0]=0;pressed[1]=-1;target[0]=null;
                if(!event.isCanceled()&&chosen instanceof Button&&chosen.isEnabled()
                        && (key==KeyEvent.KEYCODE_BUTTON_B||chosen==dialog.getCurrentFocus())
                        && (chosen==dialog.getButton(DialogInterface.BUTTON_NEGATIVE)
                            ||chosen==dialog.getButton(DialogInterface.BUTTON_POSITIVE)))chosen.performClick();
            }
            return true;
        });
        dialog.show();
    }
}
