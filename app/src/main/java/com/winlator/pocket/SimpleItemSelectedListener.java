package com.winlator.pocket;

import android.view.View;
import android.widget.AdapterView;

import com.winlator.core.Callback;

/** AdapterView.OnItemSelectedListener that only cares about the selected position. */
class SimpleItemSelectedListener implements AdapterView.OnItemSelectedListener {
    private final Callback<Integer> callback;

    SimpleItemSelectedListener(Callback<Integer> callback) {
        this.callback = callback;
    }

    @Override
    public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
        callback.call(position);
    }

    @Override
    public void onNothingSelected(AdapterView<?> parent) {}
}
