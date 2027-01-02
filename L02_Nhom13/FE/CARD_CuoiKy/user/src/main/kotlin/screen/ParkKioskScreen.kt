package screen

import Navigator
import Screen
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.*
import androidx.compose.material.TabRowDefaults.tabIndicatorOffset
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import component.GateAndGamesTab
import component.MemberPinLoginTab
import data.repository.CardRepository
import ui.*
import utils.CardManager

@Composable
fun ParkKioskScreen(navigator: Navigator, repository: CardRepository) {
    var selectedTab by remember { mutableStateOf(0) }
    val tabs = listOf("Vào/Ra khu vui chơi", "Đăng nhập")

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(ParkColors.Background)
            .verticalScroll(rememberScrollState()),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier.width(760.dp).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            AppCard(modifier = Modifier.fillMaxWidth(), padding = 16.dp) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text("Cổng Công Viên", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = ParkColors.TextPrimary)
                        Text("Thẻ đã kết nối", fontSize = 13.sp, color = ParkColors.Success, fontWeight = FontWeight.Medium)
                    }
                    SecondaryButton(
                        text = "Rút thẻ",
                        onClick = {
                            CardManager.disconnect()
                            navigator.navigateTo(Screen.ConnectCard)
                        }
                    )
                }
            }

            AppCard(modifier = Modifier.fillMaxWidth(), padding = 24.dp) {
                TabRow(
                    selectedTabIndex = selectedTab,
                    backgroundColor = ParkColors.SurfaceMuted,
                    contentColor = ParkColors.Primary,
                    modifier = Modifier.fillMaxWidth(),
                    indicator = { tabPositions ->
                        TabRowDefaults.Indicator(
                            Modifier.tabIndicatorOffset(tabPositions[selectedTab]),
                            color = ParkColors.Primary,
                            height = 3.dp
                        )
                    }
                ) {
                    tabs.forEachIndexed { index, title ->
                        Tab(
                            selected = selectedTab == index,
                            onClick = { selectedTab = index },
                            text = {
                                Text(
                                    title,
                                    fontSize = 15.sp,
                                    color = if (selectedTab == index) ParkColors.Primary else ParkColors.TextSecondary,
                                    fontWeight = if (selectedTab == index) FontWeight.Bold else FontWeight.Normal
                                )
                            },
                            modifier = Modifier.padding(vertical = 10.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(24.dp))

                when (selectedTab) {
                    0 -> GateAndGamesTab(repository)
                    1 -> MemberPinLoginTab(navigator)
                }
            }
        }
    }
}
