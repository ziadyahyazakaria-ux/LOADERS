package com.example.ui.navigation

import kotlinx.serialization.Serializable

@Serializable
sealed interface LoadersRoute {
  @Serializable data object Home : LoadersRoute
  @Serializable data object Downloads : LoadersRoute
  @Serializable data object Library : LoadersRoute
  @Serializable data object Settings : LoadersRoute
  @Serializable data object Licenses : LoadersRoute
}
