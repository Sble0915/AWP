package com.awp.mobile.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.awp.mobile.steam.SteamAuthState

@Composable
fun SteamLoginDialog(
    authState: SteamAuthState,
    defaultUsername: String,
    onLogin: (username: String, password: String) -> Unit,
    onSubmitGuardCode: (String) -> Unit,
    onSwitchToGuardCode: () -> Unit,
    onCancelLogin: () -> Unit,
    onDismiss: () -> Unit,
) {
    var username by remember { mutableStateOf(defaultUsername) }
    var password by remember { mutableStateOf("") }
    var guardCode by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                when (authState) {
                    is SteamAuthState.WaitingMobileApproval -> "Steam 모바일 승인 대기"
                    is SteamAuthState.NeedsGuardCode -> "Steam Guard 코드 입력"
                    else -> "Steam 계정 로그인"
                },
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                when (authState) {
                    is SteamAuthState.Connecting -> {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                            Text("Steam 서버에 연결 중...")
                        }
                    }

                    is SteamAuthState.WaitingMobileApproval -> {
                        Text("Steam 모바일 앱에서 로그인을 승인한 뒤 이 앱으로 돌아오세요. 앱을 전환해도 인증 세션이 유지됩니다.")
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        Text(
                            "계정: ${authState.username}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (authState.canFallbackToCode) {
                            OutlinedButton(
                                onClick = onSwitchToGuardCode,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("대신 5자리 Steam Guard 코드 입력")
                            }
                        }
                    }

                    is SteamAuthState.NeedsGuardCode -> {
                        Text(authState.message, style = MaterialTheme.typography.bodyMedium)
                        OutlinedTextField(
                            value = guardCode,
                            onValueChange = { guardCode = it },
                            label = { Text(if (authState.isEmail) "이메일 코드" else "Steam Guard 5자리 코드") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    else -> {
                        Text(
                            "외부 서버 없이 기기에서 Steam CDN으로 워크샵 파일을 직접 내려받습니다. (로그인 토큰만 기기 내부에 저장)",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        OutlinedTextField(
                            value = username,
                            onValueChange = { username = it },
                            label = { Text("Steam 아이디") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = password,
                            onValueChange = { password = it },
                            label = { Text("비밀번호") },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            modifier = Modifier.fillMaxWidth()
                        )
                        if (authState is SteamAuthState.Error) {
                            Text(
                                authState.message,
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            when (authState) {
                is SteamAuthState.NeedsGuardCode -> {
                    Button(
                        onClick = {
                            if (guardCode.isNotBlank()) {
                                onSubmitGuardCode(guardCode)
                                guardCode = ""
                            }
                        },
                        enabled = guardCode.isNotBlank()
                    ) { Text("인증") }
                }

                is SteamAuthState.Connecting, is SteamAuthState.WaitingMobileApproval -> {
                    TextButton(onClick = onDismiss) { Text("백그라운드 대기") }
                }

                else -> {
                    Button(
                        onClick = { onLogin(username, password) },
                        enabled = username.isNotBlank() && password.isNotBlank()
                    ) { Text("로그인") }
                }
            }
        },
        dismissButton = {
            if (authState is SteamAuthState.Connecting || authState is SteamAuthState.WaitingMobileApproval) {
                TextButton(
                    onClick = {
                        onCancelLogin()
                        onDismiss()
                    }
                ) { Text("취소") }
            } else {
                TextButton(onClick = onDismiss) { Text("닫기") }
            }
        }
    )
}
