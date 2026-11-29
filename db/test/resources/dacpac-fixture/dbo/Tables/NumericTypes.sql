CREATE TABLE [dbo].[NumericTypes] (
    [TinyIntCol]    TINYINT          NOT NULL,
    [SmallIntCol]   SMALLINT         NOT NULL,
    [IntCol]        INT              NOT NULL,
    [BigIntCol]     BIGINT           NOT NULL,
    [BitCol]        BIT              NOT NULL,
    [DecimalCol]    DECIMAL (18, 4)  NOT NULL,
    [NumericCol]    NUMERIC (10, 2)  NOT NULL,
    [MoneyCol]      MONEY            NOT NULL,
    [SmallMoneyCol] SMALLMONEY       NOT NULL,
    [FloatCol]      FLOAT            NOT NULL,
    [Float24Col]    FLOAT (24)       NOT NULL,
    [RealCol]       REAL             NOT NULL
);
