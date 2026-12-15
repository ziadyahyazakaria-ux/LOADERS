package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.domain.model.ThemeMode
import com.example.ui.theme.BrandDisplayFont
import com.example.ui.theme.LoadersTheme

@Composable
fun LoadersWordmark(
  modifier: Modifier = Modifier,
) {
  Row(
    modifier = modifier,
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Text(
      text = stringResource(R.string.brand_wordmark),
      fontFamily = BrandDisplayFont,
      fontWeight = FontWeight.Bold,
      fontSize = 22.sp,
      letterSpacing = 1.2.sp,
      color = MaterialTheme.colorScheme.onSurface,
      maxLines = 1,
      softWrap = false,
    )

    // Small separate yellow accent badge
    Surface(
      color = MaterialTheme.colorScheme.secondary,
      shape = RoundedCornerShape(50),
    ) {
      Text(
        text = stringResource(R.string.brand_tagline),
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSecondary,
        maxLines = 1,
        softWrap = false,
        modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
      )
    }
  }
}

@Preview(showBackground = true)
@Composable
private fun LoadersWordmarkLightPreview() {
  LoadersTheme(themeMode = ThemeMode.LIGHT) {
    LoadersWordmark(modifier = Modifier.padding(16.dp))
  }
}

@Preview(showBackground = true)
@Composable
private fun LoadersWordmarkDarkPreview() {
  LoadersTheme(themeMode = ThemeMode.DARK) {
    Surface(color = MaterialTheme.colorScheme.background) {
      LoadersWordmark(modifier = Modifier.padding(16.dp))
    }
  }
}
