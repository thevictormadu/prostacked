namespace Demo;

public sealed class AuthService
{
    public string Register(string email) => email.Trim().ToLowerInvariant();
    
    public string Register2(string email) => email.Trim().ToLowerInvariant();
}
