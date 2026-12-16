package voice.core.googledrive.api

import retrofit2.Call
import retrofit2.Response
import retrofit2.http.Field
import retrofit2.http.FormUrlEncoded
import retrofit2.http.GET
import retrofit2.http.POST

internal interface GoogleOAuthApi {

  @FormUrlEncoded
  @POST("token")
  suspend fun exchangeCode(
    @Field("code") code: String,
    @Field("client_id") clientId: String,
    @Field("redirect_uri") redirectUri: String,
    @Field("code_verifier") codeVerifier: String,
    @Field("grant_type") grantType: String = "authorization_code",
  ): TokenResponse

  @FormUrlEncoded
  @POST("token")
  fun refreshToken(
    @Field("refresh_token") refreshToken: String,
    @Field("client_id") clientId: String,
    @Field("grant_type") grantType: String = "refresh_token",
  ): Call<TokenResponse>

  @FormUrlEncoded
  @POST("revoke")
  suspend fun revokeToken(@Field("token") token: String): Response<Unit>
}

internal interface GoogleUserInfoApi {

  @GET("oauth2/v3/userinfo") suspend fun userInfo(): UserInfoResponse
}
