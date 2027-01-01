package org.x8lab.keyboard;

import android.inputmethodservice.InputMethodService;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.InputConnection;
import android.widget.*;

/** Single-process guest IME. No storage, suggestions or network permissions. */
public final class Keys extends InputMethodService {
    private boolean shifted;
    @Override public View onCreateInputView() {
        LinearLayout panel=new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackgroundColor(0xff182125);
        String[] rows=shifted ? new String[]{"!@#$%^&*()","QWERTYUIOP","ASDFGHJKL","↑ZXCVBNM⌫","_:/ -,?↵"}
                : new String[]{"1234567890","qwertyuiop","asdfghjkl","↑zxcvbnm⌫","@:/ -,.↵"};
        for (String row:rows) {
            LinearLayout line=new LinearLayout(this);
            for (char key:row.toCharArray()) {
                Button b=new Button(this);
                b.setAllCaps(false);
                b.setPadding(0,0,0,0);
                b.setText(key==' ' ? "Space" : String.valueOf(key));
                b.setOnClickListener(v -> type(key));
                line.addView(b,new LinearLayout.LayoutParams(0,-2,key==' ' ? 3 : 1));
            }
            panel.addView(line);
        }
        return panel;
    }
    private void type(char key) {
        InputConnection input=getCurrentInputConnection();
        if (input==null) return;
        switch (key) {
            case '↑': shifted=!shifted; setInputView(onCreateInputView()); break;
            case '⌫': sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL); break;
            case '↵': if (!sendDefaultEditorAction(true)) sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER); break;
            default: input.commitText(String.valueOf(key),1);
        }
    }
}
