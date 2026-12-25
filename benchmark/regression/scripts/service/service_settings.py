from pydantic_settings import BaseSettings


class Settings(BaseSettings):
    SECRET_KEY: str = "dev"
    PUBLIC_KEY: str = ""
    ALGORITHM: str = "ES512"


settings = Settings()
