declare module 'sm-crypto' {
  export const sm4: {
    encrypt(text: string, key: string): string;
    decrypt(text: string, key: string): string;
  };
}

declare module 'lunar-javascript' {
  interface SolarDate {
    getWeekInChinese(): string;
    toYmd(): string;
  }
  interface LunarDate {
    getMonthInChinese(): string;
    getDayInChinese(): string;
    getJieQi(): string;
    getNextJieQi(): { getName(): string; getSolar(): SolarDate };
  }
  export const Solar: { fromDate(date: Date): SolarDate };
  export const Lunar: { fromDate(date: Date): LunarDate };
}
