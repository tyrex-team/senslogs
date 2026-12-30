package fr.inria.tyrex.senslogs.ui;

import android.content.Intent;
import android.os.Bundle;

import androidx.activity.OnBackPressedCallback;
import androidx.fragment.app.Fragment;

import fr.inria.tyrex.senslogs.Application;
import fr.inria.tyrex.senslogs.ui.utils.SingleFragmentActivity;

/**
 * This activity handles only {@link SingleFragmentActivity}
 */
public class RecordActivity extends SingleFragmentActivity {

    RecordFragment fragment = new RecordFragment();

    @Override
    protected Fragment createFragment() {
        return fragment = new RecordFragment();
    }


    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // Restored in a new process: the session is gone and the main screen offers to recover it.
        if (!((Application) getApplication()).getRecorder().hasSession()) {
            finish();
            return;
        }
        getSupportActionBar().setDisplayHomeAsUpEnabled(true);
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                fragment.cancelAction();
            }
        });
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        fragment.onNewIntent(intent);
    }

}