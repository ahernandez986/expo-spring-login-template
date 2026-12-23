export enum SecurityLevel {
  NONE = 0,
  SECRET = 1,
}

export const getEnrolledLevelAsync = jest.fn(async () => SecurityLevel.SECRET);

/** The person enters the right passcode, unless a test says otherwise. */
export const authenticateAsync = jest.fn(
  async (_options: object): Promise<{ success: true } | { success: false; error: string }> => ({ success: true }),
);
