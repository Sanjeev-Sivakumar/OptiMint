package com.optimint.sandbox

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.fragment.app.FragmentActivity
import com.optimint.sandbox.ui.OptiMintAppRoot
import com.optimint.sandbox.ui.OptiMintTheme
import com.optimint.sandbox.ui.OptiMintViewModel

class MainActivity : FragmentActivity() {

    private val viewModel: OptiMintViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val initialTab = intent?.getIntExtra("extra_open_tab", 0) ?: 0
        val initialAmt = intent?.getIntExtra("extra_optibeam_amount", -1)
            ?.takeIf { it > 0 }

        setContent {
            val uiState by viewModel.uiState.collectAsState()
            OptiMintTheme {
                OptiMintAppRoot(
                    state = uiState,
                    viewModel = viewModel,
                    initialTab = initialTab,
                    initialOptiBeamAmount = initialAmt
                )
            }
        }
    }
}
