package icdf.sndc.ims.data.remote

import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.POST

interface AuthApi {
    @POST("auth/register")
    suspend fun register(@Body body: RegisterRequest): AuthResponse

    @POST("auth/login")
    suspend fun login(@Body body: LoginRequest): AuthResponse

    /** 免登入檢視：取得只能讀取的 Token。 */
    @POST("auth/guest")
    suspend fun guest(): AuthResponse

    @GET("auth/me")
    suspend fun me(): UserDto
}
