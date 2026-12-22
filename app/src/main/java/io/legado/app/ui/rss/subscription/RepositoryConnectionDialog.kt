package io.legado.app.ui.rss.subscription

import android.os.Bundle
import android.view.View
import androidx.fragment.app.activityViewModels
import io.legado.app.R
import io.legado.app.base.BaseDialogFragment
import io.legado.app.databinding.DialogSourceRepositoryBinding
import io.legado.app.utils.setLayout
import io.legado.app.utils.viewbindingdelegate.viewBinding

/** One restorable dialog with a scrolling form and always-visible actions. */
class RepositoryConnectionDialog : BaseDialogFragment(R.layout.dialog_source_repository) {
    private val binding by viewBinding(DialogSourceRepositoryBinding::bind)
    private val syncModel by activityViewModels<RuleSubSyncViewModel>()

    override fun onStart() {
        super.onStart()
        setLayout(0.92f, 0.85f)
    }

    override fun onFragmentCreated(view: View, savedInstanceState: Bundle?) {
        if (savedInstanceState == null && arguments?.getInt("sourceType", 0) == 1) {
            binding.repositoryRss.isChecked = true
        }
        binding.repositoryKind.setOnCheckedChangeListener { _, checkedId -> updateDescription(checkedId) }
        updateDescription(binding.repositoryKind.checkedRadioButtonId)
        binding.btnConnectCancel.setOnClickListener { dismiss() }
        binding.btnConnectConfirm.setOnClickListener {
            if (syncModel.busy.value == true) return@setOnClickListener
            dismiss()
        }
        syncModel.busy.observe(viewLifecycleOwner) { binding.btnConnectConfirm.isEnabled = !it }
    }

    override fun onViewStateRestored(savedInstanceState: Bundle?) {
        super.onViewStateRestored(savedInstanceState)
        updateDescription(binding.repositoryKind.checkedRadioButtonId)
    }

    private fun updateDescription(checkedId: Int) {
        binding.repositoryScopeDescription.setText(when (checkedId) {
            R.id.repository_book_collections -> R.string.source_repository_book_collections_scope
            R.id.repository_rss -> R.string.source_repository_rss_scope
            R.id.repository_rss_collections -> R.string.source_repository_rss_collections_scope
            else -> R.string.source_repository_books_scope
        })
    }
}
