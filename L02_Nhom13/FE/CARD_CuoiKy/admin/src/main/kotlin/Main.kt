import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.Icon
import androidx.compose.material.Text
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import data.api.RetrofitInstance
import data.repository.LoginRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import screen.*
import ui.*
import utils.CardManager
import viewmodel.LoginScreenModel

sealed class Screen {
    object Login : Screen()
    object FeatureMenu : Screen()
    object CardList : Screen()
    object ManageGames : Screen()
    object Stats : Screen()
    object Dashboard : Screen()
    object CreateCard : Screen()
    object ManageCard : Screen()
    object DepositMoney : Screen()
    object UpdatePin : Screen()
    object UpdateExpired : Screen()
    object ViewCardInfo : Screen()
}

class Navigator {
    var currentScreen by mutableStateOf<Screen>(
        if (utils.AuthPrefs.isLoggedIn()) Screen.CardList else Screen.Login
    )

    fun navigateTo(screen: Screen) {
        currentScreen = screen
    }
}

@Composable
fun App() {
    val navigator = remember { Navigator() }
    val loginRepository = remember { LoginRepository(RetrofitInstance.loginApi) }
    val loginScreenModel = remember { LoginScreenModel(loginRepository) }
    val cardRepository = remember { data.repository.CardRepository(RetrofitInstance.cardApi) }

    ParkTheme {
        Crossfade(
            targetState = navigator.currentScreen,
            animationSpec = tween(200),
            modifier = Modifier.fillMaxSize().background(ParkColors.Background)
        ) { screen ->
            when (screen) {
                Screen.Login -> LoginScreen(loginScreenModel, navigator)
                Screen.FeatureMenu,
                Screen.CardList,
                Screen.ManageGames,
                Screen.Stats,
                Screen.ViewCardInfo,
                Screen.CreateCard,
                Screen.ManageCard,
                Screen.DepositMoney,
                Screen.UpdateExpired,
                Screen.UpdatePin,
                Screen.Dashboard -> AdminWorkspaceShell(
                    currentScreen = if (screen == Screen.FeatureMenu) Screen.CardList else screen,
                    navigator = navigator,
                    cardRepository = cardRepository,
                    onLogout = {
                        CardManager.disconnect()
                        loginScreenModel.logout()
                        navigator.navigateTo(Screen.Login)
                    }
                )
            }
        }
    }
}

@Composable
private fun AdminWorkspaceShell(
    currentScreen: Screen,
    navigator: Navigator,
    cardRepository: data.repository.CardRepository,
    onLogout: () -> Unit
) {
    val isCardRequiredScreen = currentScreen !in listOf(Screen.CardList, Screen.ManageGames, Screen.Stats)
    val isCardConnected = CardManager.isConnectedState && CardManager.activeCard != null
    val scope = rememberCoroutineScope()
    var isConnecting by remember { mutableStateOf(false) }
    var connectError by remember { mutableStateOf<String?>(null) }
    var showEmptyCardDialog by remember { mutableStateOf(false) }

    fun connectCardInline() {
        scope.launch {
            isConnecting = true
            connectError = null
            try {
                val res = withContext(Dispatchers.IO) {
                    CardManager.connectInline()
                }
                if (res.isEmpty) {
                    if (currentScreen != Screen.CreateCard) {
                        showEmptyCardDialog = true
                    }
                } else if (res.dbId != null) {
                    val status = cardRepository.getCardStatus(res.dbId).getOrNull()
                    if (status != null && !status.fullName.isNullOrBlank()) {
                        CardManager.connectedCardLabel = "Đang cắm: Thẻ #${res.dbId} — ${status.fullName}"
                    }
                }
            } catch (e: Exception) {
                connectError = e.message ?: "Không thể kết nối đầu đọc"
            } finally {
                isConnecting = false
            }
        }
    }

    LaunchedEffect(currentScreen) {
        connectError = null
    }

    Row(modifier = Modifier.fillMaxSize().background(ParkColors.Background)) {
        val menuScrollState = rememberScrollState()
        Column(
            modifier = Modifier.width(268.dp).fillMaxHeight().background(ParkColors.Surface)
                .border(1.dp, ParkColors.Border).padding(horizontal = 16.dp, vertical = 14.dp)
        ) {
            // Phần đầu cố định: Logo + Trạng thái thẻ
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(
                        modifier = Modifier.size(40.dp).clip(RoundedCornerShape(10.dp)).background(ParkColors.Primary),
                        contentAlignment = Alignment.Center
                    ) { Icon(Icons.Rounded.CreditCard, null, tint = Color.White, modifier = Modifier.size(22.dp)) }
                    Column {
                        Text("Thẻ Công Viên", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = ParkColors.TextPrimary)
                        Text("Quản trị viên", fontSize = 12.sp, color = ParkColors.TextSecondary)
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                        .background(if (isCardConnected) ParkColors.SuccessBg else ParkColors.SurfaceMuted)
                        .border(1.dp, if (isCardConnected) ParkColors.SuccessBorder else ParkColors.Border, RoundedCornerShape(10.dp))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        if (isCardConnected) Icons.Rounded.CheckCircle else Icons.Rounded.SensorsOff,
                        null,
                        tint = if (isCardConnected) ParkColors.Success else ParkColors.TextSecondary,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        if (isCardConnected) (CardManager.connectedCardLabel ?: "Thẻ đã kết nối") else "Chưa cắm thẻ",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (isCardConnected) ParkColors.Success else ParkColors.TextSecondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (connectError != null && !isCardRequiredScreen) {
                    Text(connectError!!, fontSize = 11.sp, color = ParkColors.Error)
                }

                Box(Modifier.fillMaxWidth().height(1.dp).background(ParkColors.Border))
            }

            Spacer(Modifier.height(8.dp))

            // Phần menu ở giữa cuộn được + có thanh cuộn dọc hiển thị rõ
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(menuScrollState)
                        .padding(end = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text("QUẢN TRỊ HỆ THỐNG", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = ParkColors.TextSecondary)
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        SidebarNavItem("Danh sách thẻ", Icons.Rounded.CreditScore, currentScreen == Screen.CardList) { navigator.navigateTo(Screen.CardList) }
                        SidebarNavItem("Quản lý trò chơi", Icons.Rounded.Attractions, currentScreen == Screen.ManageGames) { navigator.navigateTo(Screen.ManageGames) }
                        SidebarNavItem("Thống kê", Icons.Rounded.BarChart, currentScreen == Screen.Stats) { navigator.navigateTo(Screen.Stats) }
                    }

                    Box(Modifier.fillMaxWidth().height(1.dp).background(ParkColors.Border))

                    Text("QUẢN LÝ THẺ", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = ParkColors.TextSecondary)
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        SidebarNavItem("Thông tin thẻ", Icons.Rounded.Badge, currentScreen == Screen.ViewCardInfo) { navigator.navigateTo(Screen.ViewCardInfo) }
                        SidebarNavItem("Cấp thẻ mới", Icons.Rounded.PersonAdd, currentScreen == Screen.CreateCard) { navigator.navigateTo(Screen.CreateCard) }
                        SidebarNavItem("Cập nhật thông tin", Icons.Rounded.EditNote, currentScreen == Screen.ManageCard) { navigator.navigateTo(Screen.ManageCard) }
                        SidebarNavItem("Nạp tiền tại quầy", Icons.Rounded.AccountBalanceWallet, currentScreen == Screen.DepositMoney) { navigator.navigateTo(Screen.DepositMoney) }
                        SidebarNavItem("Gia hạn vé tháng", Icons.Rounded.EventAvailable, currentScreen == Screen.UpdateExpired) { navigator.navigateTo(Screen.UpdateExpired) }
                        SidebarNavItem("Đổi PIN (Quản trị)", Icons.Rounded.Password, currentScreen == Screen.UpdatePin) { navigator.navigateTo(Screen.UpdatePin) }
                        SidebarNavItem("Mở khóa thẻ", Icons.Rounded.LockOpen, currentScreen == Screen.Dashboard) { navigator.navigateTo(Screen.Dashboard) }
                    }
                }

                VerticalScrollbar(
                    adapter = rememberScrollbarAdapter(menuScrollState),
                    modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
                    style = darkScrollbarStyle()
                )
            }

            Spacer(Modifier.height(10.dp))

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (isCardConnected) {
                    SecondaryButton(
                        text = "Ngắt kết nối thẻ",
                        onClick = {
                            CardManager.disconnect()
                            navigator.navigateTo(Screen.CardList)
                        },
                        leadingIcon = Icons.Rounded.LinkOff,
                        textColor = ParkColors.Error,
                        borderColor = ParkColors.ErrorBorder,
                        modifier = Modifier.fillMaxWidth()
                    )
                } else {
                    PrimaryButton(
                        text = if (isConnecting) "Đang kết nối..." else "Kết nối thẻ",
                        onClick = { connectCardInline() },
                        enabled = !isConnecting,
                        isLoading = isConnecting,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                SecondaryButton(
                    text = "Đăng xuất",
                    onClick = onLogout,
                    leadingIcon = Icons.Rounded.Logout,
                    textColor = ParkColors.TextSecondary,
                    borderColor = ParkColors.Border,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        Box(modifier = Modifier.weight(1f).fillMaxHeight().padding(28.dp)) {
            if (isCardRequiredScreen && !isCardConnected) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    AppCard(modifier = Modifier.width(440.dp)) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
                            Icon(Icons.Rounded.Contactless, null, tint = ParkColors.Primary, modifier = Modifier.size(48.dp))
                            Text("Chưa kết nối thẻ trên đầu đọc", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = ParkColors.TextPrimary)
                            Text("Đặt thẻ lên đầu đọc và nhấn Kết nối thẻ ngay tại đây.", fontSize = 13.sp, color = ParkColors.TextSecondary)
                            StatusBanner(connectError, isError = true)
                            PrimaryButton(
                                text = if (isConnecting) "Đang kết nối..." else "Kết nối thẻ ngay",
                                onClick = { connectCardInline() },
                                enabled = !isConnecting,
                                isLoading = isConnecting,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                }
            } else {
                AnimatedContent(
                    targetState = currentScreen,
                    transitionSpec = {
                        (fadeIn(tween(180, easing = FastOutSlowInEasing)) +
                            slideInHorizontally(tween(180, easing = FastOutSlowInEasing)) { 18 })
                            .togetherWith(fadeOut(tween(100)))
                    }
                ) { active ->
                    when (active) {
                        Screen.CardList -> CardListScreen(cardRepository)
                        Screen.ManageGames -> ManageGamesScreen(cardRepository)
                        Screen.Stats -> AdminStatsScreen(cardRepository)
                        Screen.Dashboard -> UnlockCardScreen(navigator, cardRepository)
                        Screen.CreateCard -> CreateCardScreen(navigator)
                        Screen.ManageCard -> ManageCardScreen(navigator, cardRepository)
                        Screen.DepositMoney -> DepositMoneyScreen(navigator, cardRepository)
                        Screen.UpdatePin -> UpdatePinScreen(navigator, cardRepository)
                        Screen.UpdateExpired -> UpdateExpiredScreen(navigator, cardRepository)
                        else -> ViewCardInfoScreen(navigator)
                    }
                }
            }
        }
    }

    if (showEmptyCardDialog) {
        androidx.compose.material.AlertDialog(
            onDismissRequest = { showEmptyCardDialog = false },
            title = {
                Text("Phát hiện phôi thẻ trắng", fontWeight = FontWeight.Bold, color = ParkColors.TextPrimary)
            },
            text = {
                Text(
                    "Thẻ đang cắm chưa được khởi tạo dữ liệu. Bạn có muốn chuyển sang màn Cấp thẻ mới không?",
                    fontSize = 14.sp,
                    color = ParkColors.TextSecondary
                )
            },
            confirmButton = {
                androidx.compose.material.Button(
                    onClick = {
                        showEmptyCardDialog = false
                        navigator.navigateTo(Screen.CreateCard)
                    },
                    colors = androidx.compose.material.ButtonDefaults.buttonColors(
                        backgroundColor = ParkColors.Primary,
                        contentColor = Color.White
                    ),
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Text("Cấp thẻ mới", fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                androidx.compose.material.TextButton(onClick = { showEmptyCardDialog = false }) {
                    Text("Để sau", color = ParkColors.TextSecondary)
                }
            },
            backgroundColor = ParkColors.Surface,
            shape = RoundedCornerShape(14.dp)
        )
    }
}

fun main() = application {
    Window(
        onCloseRequest = {
            CardManager.disconnect()
            exitApplication()
        },
        title = "Thẻ Công Viên — Quản trị viên",
        state = rememberWindowState(width = 1220.dp, height = 800.dp)
    ) {
        App()
    }
}
