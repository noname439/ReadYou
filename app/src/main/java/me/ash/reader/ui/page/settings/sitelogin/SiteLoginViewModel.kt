package me.ash.reader.ui.page.settings.sitelogin

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import me.ash.reader.infrastructure.rss.ReaderCacheHelper
import me.ash.reader.infrastructure.sitelogin.SiteLogin
import me.ash.reader.infrastructure.sitelogin.SiteLoginPreset
import me.ash.reader.infrastructure.sitelogin.SiteLoginRepository
import me.ash.reader.infrastructure.sitelogin.SiteLoginStatus

@HiltViewModel
class SiteLoginViewModel
@Inject
constructor(
    private val repository: SiteLoginRepository,
    private val readerCacheHelper: ReaderCacheHelper,
) : ViewModel() {

    val sites: StateFlow<List<SiteLogin>> = repository.sites

    fun status(site: SiteLogin): SiteLoginStatus = repository.status(site)

    fun get(domain: String): SiteLogin? = repository.get(domain)

    fun add(preset: SiteLoginPreset): SiteLogin? =
        repository.add(preset.name, preset.domain, preset.loginUrl)

    fun addCustom(input: String): SiteLogin? {
        val domain = SiteLoginRepository.normalizeDomain(input) ?: return null
        val url = input.trim().takeIf { it.startsWith("http://") || it.startsWith("https://") }
        return repository.add(domain, domain, url)
    }

    fun remove(domain: String) = repository.remove(domain)

    fun cookieNames(domain: String): Set<String> = repository.cookieNames(domain)

    /** Returns whether the site now has a login session. */
    fun finishLogin(domain: String, before: Set<String>): Boolean {
        repository.finishLogin(domain, before)
        // Full articles fetched before logging in are only the free teaser: fetch them again.
        viewModelScope.launch { readerCacheHelper.clearCache() }
        val site = repository.get(domain) ?: return false
        return repository.status(site) == SiteLoginStatus.LoggedIn
    }
}
